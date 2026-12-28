package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.SudoConstants;
import org.jahia.community.sudo.audit.AuditList;
import org.jahia.community.sudo.audit.SecurityEvents;
import org.jahia.community.sudo.audit.SudoAudit;
import org.jahia.community.sudo.cluster.ClusterState;
import org.jahia.community.sudo.cluster.SudoCluster;
import org.jahia.community.sudo.config.FilePlaceholders;
import org.jahia.community.sudo.config.IssueCode;
import org.jahia.community.sudo.config.SudoSettings;
import org.osgi.service.cm.ConfigurationAdmin;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Reads and saves the settings of the module for the page of the administration, and tells the
 * administrator about each change of the configuration.
 * <p>
 * The user of the request needs the permission {@value SudoConstants#PERMISSION_SETTINGS} on the
 * root node, for each read and each save. Whoever saves the settings can write a rule for
 * themselves, so the permission is as strong as root.
 * <p>
 * The configuration stays the source of truth: a save goes through the ConfigurationAdmin, which
 * writes the file of karaf/etc, and the module reads it back as for any other change. A change of
 * the file, or of the page, writes one audit line on each node and sends one mail. In a cluster,
 * only the processing node sends the mail; a single server is its own processing node.
 */
@Component(service = SettingsAdminService.class, immediate = true, configurationPid = SudoConstants.CONFIG_PID)
public class SettingsAdminService {

    private static final Logger LOGGER = LoggerFactory.getLogger(SettingsAdminService.class);
    /** How long a save waits for the module to read the new configuration, before it answers anyway. */
    static final long APPLY_PATIENCE_MILLIS = 5000L;

    private final ConfigChangeTracker tracker = new ConfigChangeTracker(System::currentTimeMillis);
    private final Object saveLock = new Object();
    private final AtomicReference<SettingsStore> store = new AtomicReference<>();
    private final AtomicReference<AccessCheck> access = new AtomicReference<>(new JcrAccessCheck());
    private final AtomicReference<ChangeNotifier> notifier = new AtomicReference<>();
    private final AtomicReference<ScheduledExecutorService> mailExecutor = new AtomicReference<>();
    private final AtomicReference<SettingsSnapshot> snapshot = new AtomicReference<>();
    private final AtomicReference<SudoCluster> cluster = new AtomicReference<>();
    private final AtomicReference<MailScheduler> scheduler = new AtomicReference<>();
    private final AtomicReference<ClusterChanges> origins = new AtomicReference<>();
    private final AtomicReference<Runnable> subscription = new AtomicReference<>();
    private final AtomicReference<SecurityEvents> securityEvents = new AtomicReference<>(new SecurityEvents());

    @Reference
    public void setConfigurationAdmin(ConfigurationAdmin configurationAdmin) {
        store.set(new ConfigAdminSettingsStore(configurationAdmin));
    }

    /** The messages between the nodes of a cluster; it sends nothing on a single server. */
    @Reference
    public void setCluster(SudoCluster sudoCluster) {
        cluster.set(sudoCluster);
    }

    /** The events for a security log; they go nowhere until OSGi gives the service. */
    @Reference
    public void setSecurityEvents(SecurityEvents securityEvents) {
        this.securityEvents.set(securityEvents);
    }

    /** Replaces what runs the end of the wait of a change; for tests. Call it before {@link #activate}. */
    void setScheduler(MailScheduler changeScheduler) {
        scheduler.set(changeScheduler);
    }

    /** Replaces the store; for tests. */
    void setStore(SettingsStore settingsStore) {
        store.set(settingsStore);
    }

    /** Replaces the check of the permission; for tests. */
    void setAccessCheck(AccessCheck accessCheck) {
        access.set(accessCheck);
    }

    /** Replaces where the last settings are kept; for tests. */
    void setSnapshot(SettingsSnapshot settingsSnapshot) {
        snapshot.set(settingsSnapshot);
    }

    /** Replaces the sender of the mails; for tests. */
    void setNotifier(ChangeNotifier changeNotifier) {
        notifier.set(changeNotifier);
    }

    /**
     * The configuration that the module reads when it starts is not a change of its own. If it
     * differs from the last settings that the module saw before it stopped, the difference was made
     * while the module was not running: it is audited and mailed as such.
     */
    @Activate
    public void activate(Map<String, Object> properties) {
        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "jahia-sudo-notification");
            thread.setDaemon(true);
            return thread;
        });
        mailExecutor.set(executor);
        scheduler.compareAndSet(null, (task, delayMillis) -> executor.schedule(task, delayMillis, TimeUnit.MILLISECONDS));
        notifier.compareAndSet(null, new ChangeNotifier(new JahiaMailGateway(), ServerIdentity.ofThisServer(),
                scheduler.get()));
        snapshot.compareAndSet(null, SettingsSnapshot.inKarafData());
        ClusterChanges changes = new ClusterChanges(tracker, cluster.get(), scheduler.get(), this::report);
        origins.set(changes);
        Map<String, String> values = FilePlaceholders.read(properties).values();
        tracker.start(values);
        if (!compareWithSnapshot(values)) {
            tracker.startedWithoutConfiguration();
        }
        SudoCluster messages = cluster.get();
        if (messages != null) {
            subscription.set(messages.subscribe(changes));
        }
    }

    /** @return true if an earlier run left a snapshot of its settings */
    private boolean compareWithSnapshot(Map<String, String> values) {
        Map<String, String> known = ConfigProperties.known(values);
        Optional<Map<String, String>> before;
        try {
            before = snapshot.get().read();
        } catch (IOException | RuntimeException e) {
            snapshotFailed("read", e);
            before = Optional.empty();
        }
        if (before.isPresent()) {
            ConfigChange change = ConfigChange.of(before.get(), values, ConfigChange.Origin.OFFLINE, null,
                    System.currentTimeMillis());
            report(change);
        }
        if (!before.equals(Optional.of(known))) {
            keepSnapshot(known);
        }
        return before.isPresent();
    }

    /**
     * A new configuration: from the page or from the file. An effective change writes one audit
     * line and sends one mail.
     */
    @Modified
    public void modified(Map<String, Object> properties) {
        Map<String, String> values = FilePlaceholders.read(properties).values();
        ConfigChange change = tracker.update(values);
        if (change.isEmpty()) {
            return;
        }
        keepSnapshot(ConfigProperties.known(values));
        if (change.getOrigin() == ConfigChange.Origin.INSTALLATION) {
            // The file that the module ships, after a start with no configuration: its start, not a change.
            return;
        }
        ClusterChanges changes = origins.get();
        if (changes == null) {
            report(change);
        } else {
            changes.route(ConfigProperties.revision(values), change);
        }
    }

    /** Audits a change whose origin is known, on each node, and mails it from the processing node only. */
    private void report(ConfigChange change) {
        if (change.isEmpty()) {
            return;
        }
        SudoCluster messages = cluster.get();
        boolean isCluster = messages != null && messages.isActive();
        // A key that is not set any more takes its default: the audit names it apart, so that the change shows.
        boolean hasRemoved = !change.getRemovedKeys().isEmpty();
        String removed = hasRemoved ? " removed={}" : "";
        AuditList keys = SudoAudit.list(change.getKeys());
        if (change.getOrigin() == ConfigChange.Origin.CLUSTER) {
            auditChanged("sudo: SETTINGS_CHANGED via=cluster user={} node={} keys={}" + removed, change, hasRemoved,
                    change.getUser(), change.getNode(), keys);
        } else if (isCluster && change.getOrigin() != ConfigChange.Origin.PAGE) {
            // The module cannot tell a change of the file of this node from one that the cluster brought.
            auditChanged("sudo: SETTINGS_CHANGED via={} user={} keys={}" + removed
                    + " file=\"this node or another node of the cluster\"", change, hasRemoved,
                    change.getOrigin().label(), change.getUser(), keys);
        } else {
            auditChanged("sudo: SETTINGS_CHANGED via={} user={} keys={}" + removed, change, hasRemoved,
                    change.getOrigin().label(), change.getUser(), keys);
        }
        if (change.getOrigin() == ConfigChange.Origin.PAGE) {
            // Only the node of the page knows the user first-hand, so each save posts one event in a cluster.
            securityEvents.get().settingsChanged(change.getUser(), change.getAddress(), change.getKeys(),
                    change.getRemovedKeys());
        }
        ChangeNotifier current = notifier.get();
        if (current != null && (messages == null || messages.isProcessingServer())) {
            current.notify(change);
        }
    }

    /** Writes the line of a change: the removed keys are the last value when the format asks for them. */
    private static void auditChanged(String format, ConfigChange change, boolean hasRemoved, Object... values) {
        if (!hasRemoved) {
            SudoAudit.info(format, values);
            return;
        }
        Object[] all = Arrays.copyOf(values, values.length + 1);
        all[values.length] = SudoAudit.list(change.getRemovedKeys());
        SudoAudit.info(format, all);
    }

    /** A snapshot that cannot be kept is a warning: the module goes on. */
    private void keepSnapshot(Map<String, String> known) {
        SettingsSnapshot current = snapshot.get();
        if (current == null) {
            return;
        }
        try {
            current.write(known);
        } catch (IOException | RuntimeException e) {
            snapshotFailed("write", e);
        }
    }

    private static void snapshotFailed(String operation, Exception e) {
        LOGGER.warn("The snapshot of the settings of the sudo module could not be {}", "read".equals(operation)
                ? "read" : "written", e);
        SudoAudit.warn("sudo: SETTINGS_SNAPSHOT_FAILED operation={} reason={}", operation, e.getClass().getSimpleName());
    }

    @Deactivate
    public void deactivate() {
        Runnable stop = subscription.getAndSet(null);
        if (stop != null) {
            stop.run();
        }
        ClusterChanges changes = origins.getAndSet(null);
        if (changes != null) {
            changes.stop();
        }
        ScheduledExecutorService executor = mailExecutor.getAndSet(null);
        if (executor != null) {
            executor.shutdown();
        }
    }

    /**
     * @param request the request of the page
     * @return the settings, as the file holds them, with the warnings of the module
     * @throws SettingsAccessDeniedException without the permission of the settings
     * @throws IOException                   when the configuration cannot be read
     */
    public SettingsView read(HttpServletRequest request) throws IOException {
        checkAccess(request, "READ");
        StoredConfiguration stored = requireStore().read();
        Map<String, String> properties = stored.getProperties();
        SudoSettings settings = SudoSettings.fromProperties(properties);
        return new SettingsView(SettingsForm.fromProperties(properties, settings), settings.getIssues(),
                ConfigProperties.revision(properties), stored.isFileBacked(), notificationStatus(),
                ConfigProperties.emptyKeys(properties))
                .withNodeState(clusterState(), settings.getRootLogin().whileUnavailable());
    }

    private ClusterState clusterState() {
        SudoCluster messages = cluster.get();
        ClusterState state = messages == null ? null : messages.state();
        return state == null ? ClusterState.SINGLE_SERVER : state;
    }

    /**
     * Saves the form, if the configuration did not change since the page read it, if the module
     * would use each value as it is, and if the request confirms each risky change. The input is
     * read after the check of the permission: a user without it gets the same refusal for any
     * input. A field that the request omits keeps the value that the configuration holds.
     *
     * @throws SettingsAccessDeniedException without the permission of the settings
     */
    public SaveOutcome save(HttpServletRequest request, SaveInput input) {
        String user = checkAccess(request, "SAVE");
        String ip = request.getRemoteAddr();
        SaveRequest save;
        try {
            // Read only now: input that cannot be read is refused as invalid, after the check of the permission.
            save = input.toRequest();
        } catch (InvalidInputException e) {
            FieldError error = new FieldError(e.getField(), IssueCode.INVALID_INPUT.name(), e.getMessage());
            return refusal(new Validation(List.of(error), List.of(), Set.of()), null, user, ip);
        }
        String written;
        Validation validation;
        synchronized (saveLock) {
            StoredConfiguration stored;
            try {
                stored = requireStore().read();
            } catch (IOException | RuntimeException e) {
                return failed(user, ip, e);
            }
            String revision = ConfigProperties.revision(stored.getProperties());
            if (!revision.equals(save.getRevision())) {
                SudoAudit.warn("sudo: SETTINGS_SAVE_REFUSED reason=CONFLICT user={} ip={}", user, ip);
                return SaveOutcome.refused(SaveOutcome.Status.CONFLICT, revision, null);
            }
            SettingsForm form = save.getForm().keeping(storedForm(stored.getProperties()), save.getOmitted());
            validation = SettingsValidator.validate(form, stored.getProperties(), stored.getPlaceholderKeys(),
                    save.getConfirmed(), save.getRemoveKeys());
            SaveOutcome refusal = refusal(validation, revision, user, ip);
            if (refusal != null) {
                return refusal;
            }
            Map<String, String> merged = ConfigProperties.merge(stored.getProperties(), form.toProperties());
            written = ConfigProperties.revision(merged);
            if (written.equals(revision)) {
                return SaveOutcome.unchanged(revision);
            }
            announceSave(written, user, ip);
            try {
                requireStore().write(merged);
            } catch (IOException | RuntimeException e) {
                tracker.forget(written);
                return failed(user, ip, e);
            }
        }
        return SaveOutcome.saved(written, validation, awaitApplied(written));
    }

    /** @return the form of the configuration now, as the page shows it: what an omitted field keeps */
    private static SettingsForm storedForm(Map<String, String> properties) {
        return SettingsForm.fromProperties(properties, SudoSettings.fromProperties(properties));
    }

    /** Tells this node, and the other nodes of a cluster, who saves the revision. */
    private void announceSave(String revision, String user, String address) {
        ClusterChanges changes = origins.get();
        if (changes == null) {
            tracker.expect(revision, user, address);
        } else {
            changes.announceSave(revision, user, address);
        }
    }

    /** @return the refusal of an invalid form or of an unconfirmed risky change; null when the save may go on */
    private static SaveOutcome refusal(Validation validation, String revision, String user, String ip) {
        if (validation.hasErrors()) {
            // The names of the fields only: a value that the module refuses is not written anywhere.
            SudoAudit.warn("sudo: SETTINGS_SAVE_REFUSED reason=INVALID user={} ip={} fields={}", user, ip,
                    SudoAudit.list(validation.getErrors().stream()
                            .map(error -> error.getField() + ":" + error.getCode()).collect(java.util.stream.Collectors.toList())));
            return SaveOutcome.refused(SaveOutcome.Status.INVALID, revision, validation);
        }
        if (!validation.getMissingConfirmations().isEmpty()) {
            SudoAudit.info("sudo: SETTINGS_SAVE_REFUSED reason=CONFIRMATION_REQUIRED user={} ip={} confirmations={}",
                    user, ip, SudoAudit.list(validation.getMissingConfirmations()));
            return SaveOutcome.refused(SaveOutcome.Status.CONFIRMATION_REQUIRED, revision, validation);
        }
        return null;
    }

    private static SaveOutcome failed(String user, String ip, Exception e) {
        LOGGER.error("The settings of the sudo module could not be saved", e);
        SudoAudit.warn("sudo: SETTINGS_SAVE_REFUSED reason=FAILED user={} ip={}", user, ip);
        return SaveOutcome.refused(SaveOutcome.Status.FAILED, null, null);
    }

    private boolean awaitApplied(String revision) {
        try {
            return tracker.awaitRevision(revision, APPLY_PATIENCE_MILLIS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** @return whether the mail about a change can be sent now, as far as the module knows */
    public NotificationStatus notificationStatus() {
        ChangeNotifier current = notifier.get();
        return current == null ? NotificationStatus.MAIL_NOT_CONFIGURED : current.status();
    }

    /** @return true if a file of karaf/etc holds the configuration; false if it is unknown or not */
    public boolean isFileBacked() {
        try {
            return requireStore().read().isFileBacked();
        } catch (IOException | RuntimeException e) {
            LOGGER.debug("The configuration could not be read", e);
            return false;
        }
    }

    /**
     * @return the real user of the request, for the audit
     * @throws SettingsAccessDeniedException without the permission; the refusal is audited
     */
    private String checkAccess(HttpServletRequest request, String operation) {
        AccessCheck check = access.get();
        String user = realUser(request, check);
        if (!check.isAllowed()) {
            SudoAudit.warn("sudo: SETTINGS_{}_REFUSED reason=FORBIDDEN user={} ip={}", operation, user,
                    request.getRemoteAddr());
            securityEvents.get().settingsRefused(user, operation, request.getRemoteAddr());
            throw new SettingsAccessDeniedException();
        }
        return user;
    }

    /** The real user: during an elevation, the user who signed in, not the account that the request runs as. */
    private static String realUser(HttpServletRequest request, AccessCheck check) {
        Object real = request.getAttribute(SudoConstants.REQUEST_ATTR_REAL_USER);
        return real instanceof String ? (String) real : check.currentUserName();
    }

    private SettingsStore requireStore() {
        SettingsStore current = store.get();
        if (current == null) {
            throw new IllegalStateException("The ConfigurationAdmin is not available");
        }
        return current;
    }
}
