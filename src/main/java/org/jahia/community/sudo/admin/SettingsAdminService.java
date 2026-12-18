package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.SudoConstants;
import org.jahia.community.sudo.audit.SudoAudit;
import org.jahia.community.sudo.config.FilePlaceholders;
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
import java.util.Map;
import java.util.Optional;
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
 * the file, or of the page, writes one audit line and sends one mail.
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

    @Reference
    public void setConfigurationAdmin(ConfigurationAdmin configurationAdmin) {
        store.set(new ConfigAdminSettingsStore(configurationAdmin));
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
        notifier.compareAndSet(null, new ChangeNotifier(new JahiaMailGateway(), ServerIdentity.ofThisServer(),
                (task, delayMillis) -> executor.schedule(task, delayMillis, TimeUnit.MILLISECONDS)));
        snapshot.compareAndSet(null, SettingsSnapshot.inKarafData());
        Map<String, String> values = FilePlaceholders.read(properties).values();
        tracker.start(values);
        compareWithSnapshot(values);
    }

    private void compareWithSnapshot(Map<String, String> values) {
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
        report(change);
    }

    private void report(ConfigChange change) {
        if (change.isEmpty()) {
            return;
        }
        SudoAudit.info("sudo: SETTINGS_CHANGED via={} user={} keys={}", change.getOrigin().label(),
                change.getUser(), SudoAudit.list(change.getKeys()));
        ChangeNotifier current = notifier.get();
        if (current != null) {
            current.notify(change);
        }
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
                ConfigProperties.revision(properties), stored.isFileBacked(), notificationStatus());
    }

    /**
     * Saves the form, if the configuration did not change since the page read it, if the module
     * would use each value as it is, and if the request confirms each risky change.
     *
     * @throws SettingsAccessDeniedException without the permission of the settings
     */
    public SaveOutcome save(HttpServletRequest request, SaveRequest save) {
        String user = checkAccess(request, "SAVE");
        String ip = request.getRemoteAddr();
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
            validation = SettingsValidator.validate(save.getForm(), stored.getProperties(), stored.getPlaceholderKeys(),
                    save.getConfirmed());
            SaveOutcome refusal = refusal(validation, revision, user, ip);
            if (refusal != null) {
                return refusal;
            }
            Map<String, String> merged = ConfigProperties.merge(stored.getProperties(), save.getForm().toProperties());
            written = ConfigProperties.revision(merged);
            if (written.equals(revision)) {
                return SaveOutcome.unchanged(revision);
            }
            tracker.expect(written, user);
            try {
                requireStore().write(merged);
            } catch (IOException | RuntimeException e) {
                tracker.forget(written);
                return failed(user, ip, e);
            }
        }
        return SaveOutcome.saved(written, validation, awaitApplied(written));
    }

    /** @return the refusal of an invalid form or of an unconfirmed risky change; null when the save may go on */
    private static SaveOutcome refusal(Validation validation, String revision, String user, String ip) {
        if (validation.hasErrors()) {
            // The names of the fields only: a value that the module refuses is not written anywhere.
            SudoAudit.warn("sudo: SETTINGS_SAVE_REFUSED reason=INVALID user={} ip={} fields={}", user, ip,
                    SudoAudit.list(validation.getErrors()));
            return SaveOutcome.refused(SaveOutcome.Status.INVALID, revision, validation);
        }
        if (!validation.getMissingConfirmations().isEmpty()) {
            SudoAudit.info("sudo: SETTINGS_SAVE_REFUSED reason=CONFIRMATION_REQUIRED user={} ip={} confirmations={}",
                    user, ip, validation.getMissingConfirmations());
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
