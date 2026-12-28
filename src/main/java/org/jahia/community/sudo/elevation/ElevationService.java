package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.SudoConstants;
import org.jahia.community.sudo.admin.ConfigProperties;
import org.jahia.community.sudo.audit.Silenced;
import org.jahia.community.sudo.audit.SecurityEvents;
import org.jahia.community.sudo.audit.SecurityEvents.Account;
import org.jahia.community.sudo.audit.SudoAudit;
import org.jahia.community.sudo.cluster.ClusterState;
import org.jahia.community.sudo.cluster.EndedElevation;
import org.jahia.community.sudo.cluster.EpochReason;
import org.jahia.community.sudo.cluster.SudoCluster;
import org.jahia.community.sudo.config.FilePlaceholders;
import org.jahia.community.sudo.config.SudoSettings;
import org.jahia.community.sudo.policy.GroupMembership;
import org.jahia.community.sudo.policy.PolicyRule;
import org.jahia.community.sudo.policy.SudoPolicy;
import org.jahia.community.sudo.proof.ProofVerifier;
import org.jahia.community.sudo.rootlogin.RootLoginSettings;
import org.jahia.community.sudo.throttle.AttemptLimiter;
import org.jahia.community.sudo.throttle.RateBudget;
import org.jahia.services.content.decorator.JCRUserNode;
import org.jahia.services.usermanager.JahiaGroupManagerService;
import org.jahia.services.usermanager.JahiaUser;
import org.jahia.services.usermanager.JahiaUserManagerService;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Deactivate;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.LongSupplier;

/**
 * Grants, checks and ends elevations.
 * <p>
 * An elevation lives in the HTTP session only, as one string attribute. Nothing is written to the
 * JCR: the session of the user holds the user, and each request is run as the target account for
 * its own duration by the servlet filter. When the sessions are replicated in a cluster, an
 * elevation is valid on every node: it carries the revision of the settings that granted it, which
 * every node computes alike, and the revocation epoch of its node, which the nodes share.
 * <p>
 * Every doubt ends an elevation: a record that cannot be read, a user that left the group of its
 * rule, a target that is gone. Ending an elevation never ends the session of the user.
 * <p>
 * A request that read the session before an elevation ended can write the session back after it.
 * So when the module ends one elevation before its expiry, every node remembers its identifier and
 * refuses the record if it comes back. An elevation that expired or that a revocation ended needs
 * no such list: its expiry, its epoch and its revision refuse it again.
 */
@Component(service = ElevationService.class, immediate = true, configurationPid = SudoConstants.CONFIG_PID)
public class ElevationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ElevationService.class);
    private static final long MILLIS_PER_SECOND = 1000L;
    /**
     * How far in the future of the clock of this node an elevation may have been granted: the clocks
     * of the nodes of a cluster differ a little. Beyond it, a clock ahead would extend the elevation.
     */
    static final long CLOCK_TOLERANCE_MILLIS = 60_000L;
    private static final int MAX_PROOF_TYPE_LENGTH = 32;
    private static final int MAX_PROOF_VALUE_LENGTH = 1024;
    private static final int MAX_TARGET_LENGTH = 255;
    private static final String SITES_ROOT = "/sites/";
    /** The refusals of requests with no signed-in user that the audit writes in a minute, as for the lines of the cluster. */
    static final int ANONYMOUS_REFUSALS_PER_MINUTE = 10;
    private static final long MINUTE_MILLIS = 60_000L;
    private static final String REFUSED_LINE = "sudo: REFUSED reason={} user={} path={} target={} proof={} ip={}";

    private final List<ProofVerifier> verifiers = new CopyOnWriteArrayList<>();
    private final AttemptLimiter limiter = new AttemptLimiter(this::now);
    private final GroupMembership membership = this::isMemberOfGroup;
    /** A client with no session can call the elevation without limit: its refusals are bounded. */
    private final RateBudget anonymousRefusalLines =
            new RateBudget(this::now, ANONYMOUS_REFUSALS_PER_MINUTE, MINUTE_MILLIS);

    private final AtomicReference<LongSupplier> clock = new AtomicReference<>(System::currentTimeMillis);
    /** The settings and their revision change together, so they are read together. */
    private final AtomicReference<State> state = new AtomicReference<>(
            new State(SudoSettings.disabled(), ConfigProperties.revision(Collections.emptyMap())));
    private final Revocation revocation = new Revocation(this::now, RevocationStore.inKarafData());
    private final AtomicReference<ClusterElevations> cluster = new AtomicReference<>();
    private final AtomicReference<Runnable> subscription = new AtomicReference<>();
    /** The thread that writes the revocation state, so that no request waits for the file. */
    private final AtomicReference<ScheduledExecutorService> writer = new AtomicReference<>();
    private volatile boolean hasGivenWriteScheduler;
    private final AtomicReference<JahiaUserManagerService> userManager = new AtomicReference<>();
    private final AtomicReference<JahiaGroupManagerService> groupManager = new AtomicReference<>();
    private final AtomicReference<SecurityEvents> securityEvents = new AtomicReference<>(new SecurityEvents());

    // ------------------------------------------------------------ wiring

    @Reference
    public void setUserManager(JahiaUserManagerService userManager) {
        this.userManager.set(userManager);
    }

    @Reference
    public void setGroupManager(JahiaGroupManagerService groupManager) {
        this.groupManager.set(groupManager);
    }

    @Reference(cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC)
    public void addVerifier(ProofVerifier verifier) {
        verifiers.add(verifier);
    }

    public void removeVerifier(ProofVerifier verifier) {
        verifiers.remove(verifier);
    }

    /** The messages between the nodes of a cluster; it sends nothing on a single server. */
    @Reference
    public void setCluster(SudoCluster sudoCluster) {
        cluster.set(new ClusterElevations(sudoCluster, revocation, limiter, this::getSettings, this::now));
    }

    /** The events for a security log; they go nowhere until OSGi gives the service. */
    @Reference
    public void setSecurityEvents(SecurityEvents securityEvents) {
        this.securityEvents.set(securityEvents);
    }

    /** Replaces the clock; for tests. */
    public void setClock(LongSupplier clock) {
        this.clock.set(clock);
    }

    /** Replaces where the revocation state is kept; for tests. */
    void setRevocationStore(RevocationStore store) {
        revocation.setStore(store);
    }

    /** Replaces the thread that writes the revocation state; for tests. */
    void setWriteScheduler(Revocation.WriteScheduler writes) {
        hasGivenWriteScheduler = true;
        revocation.setScheduler(writes);
    }

    /**
     * Reads the configuration when the module starts. The elevations of the sessions survive a
     * restart of the module or of the node, unless they were revoked, or unless the settings changed
     * meanwhile: then every elevation granted before is ended.
     *
     * @param properties properties of the OSGi configuration
     */
    @Activate
    public synchronized void activate(Map<String, Object> properties) {
        if (!hasGivenWriteScheduler) {
            startTheWriter();
        }
        Optional<String> before = revocation.load();
        String revision = apply(properties);
        if (before.isPresent() && !before.get().equals(revision)) {
            endEveryElevation(revision, "the settings changed while the module was stopped");
        } else {
            revocation.remember(revision);
        }
        ClusterElevations messages = cluster.get();
        if (messages != null) {
            subscription.set(messages.subscribeTo());
        }
    }

    @Deactivate
    public void deactivate() {
        Runnable stop = subscription.getAndSet(null);
        if (stop != null) {
            stop.run();
        }
        // What waits for the writer is written now: a stop loses no end and no grant.
        revocation.writeWhatWaits();
        ScheduledExecutorService running = writer.getAndSet(null);
        if (running != null) {
            running.shutdown();
        }
    }

    private void startTheWriter() {
        ScheduledExecutorService started = Executors.newSingleThreadScheduledExecutor(runnable -> {
            Thread thread = new Thread(runnable, "jahia-sudo-state");
            thread.setDaemon(true);
            return thread;
        });
        ScheduledExecutorService previous = writer.getAndSet(started);
        if (previous != null) {
            previous.shutdown();
        }
        revocation.setScheduler((write, delayMillis) -> schedule(started, write, delayMillis));
    }

    private static void schedule(ScheduledExecutorService on, Runnable write, long delayMillis) {
        try {
            on.schedule(write, delayMillis, TimeUnit.MILLISECONDS);
        } catch (RejectedExecutionException e) {
            // The module stops: the thread that changed the state writes it.
            LOGGER.debug("The writer of the revocation state is stopped", e);
            write.run();
        }
    }

    /**
     * Reads a new configuration. A new configuration ends every elevation, on every node of a
     * cluster: the policy that granted them may not allow them any more.
     *
     * @param properties properties of the OSGi configuration
     */
    @Modified
    public synchronized void configure(Map<String, Object> properties) {
        endEveryElevation(apply(properties), "the configuration changed");
    }

    private void endEveryElevation(String revision, String reason) {
        long epoch = revocation.advance(revision);
        LOGGER.info("Every earlier elevation is ended: {}", reason);
        ClusterElevations messages = cluster.get();
        if (messages != null) {
            messages.announceEpoch(epoch, EpochReason.SETTINGS);
        }
    }

    /** @return the revision of the settings that the module reads now */
    private String apply(Map<String, Object> properties) {
        // An empty value is refused; one that the file writes as a placeholder is read as the placeholder.
        Map<String, String> values = FilePlaceholders.read(properties).values();
        SudoSettings read = SudoSettings.fromProperties(values);
        String revision = ConfigProperties.revision(values);
        state.set(new State(read, revision));
        read.getWarnings().forEach(warning -> LOGGER.warn("Sudo configuration: {}", warning));
        LOGGER.info("Sudo is {} with {} rule(s); an elevation lasts {} s",
                read.isEnabled() ? "enabled" : "disabled", read.getRules().size(), read.getDurationSeconds());
        if (read.getRootLogin().isDenied()) {
            LOGGER.info("The direct login of root is denied, except from {} allowed address(es);"
                    + " root is reached through an elevation", read.getRootLogin().getAllowedIps().getEntries().size());
        }
        if (read.isEnabled() && read.getRules().isEmpty()) {
            LOGGER.info("Sudo has no rule: nobody can elevate. Add rule.<id>.users or rule.<id>.groups to {}.cfg",
                    SudoConstants.CONFIG_PID);
        }
        return revision;
    }

    public SudoSettings getSettings() {
        return state.get().settings;
    }

    /** @return the types of proof that can be checked now */
    public List<String> getProofTypes() {
        List<String> types = new ArrayList<>();
        verifiers.forEach(verifier -> types.add(verifier.getType()));
        return types;
    }

    // ------------------------------------------------------------ elevate

    /** @return why this user cannot start an elevation, before any rule is read; null when nothing refuses it yet */
    private static ElevationError refusalOfTheUser(SudoSettings current, JahiaUser user, HttpSession session) {
        // First: a caller who is not signed in gets this answer whether the module is on or off.
        if (user == null || session == null) {
            return ElevationError.NOT_SESSION_AUTHENTICATED;
        }
        if (!current.isEnabled()) {
            return ElevationError.DISABLED;
        }
        if (user.isRoot()) {
            return ElevationError.ALREADY_ROOT;
        }
        return null;
    }

    /**
     * Grants an elevation to the session of the request, if the user proves their identity again
     * and a rule allows it.
     *
     * @param request    the current request
     * @param proofType  type of the proof; the password when null or blank
     * @param proofValue what the user typed
     * @param target     name of the account to act as; root when null or blank
     * @return the outcome; never null
     */
    public ElevationResult elevate(HttpServletRequest request, String proofType, String proofValue, String target) {
        // Read once, before the proof is checked: a revocation or a new configuration that comes
        // meanwhile must win, so the elevation carries the revision and the epoch of the grant.
        State granting = state.get();
        long epoch = revocation.current();
        SudoSettings current = granting.settings;
        JahiaUser user = sessionUser(request);
        Attempt attempt = new Attempt(request, user, nameOfTheTarget(target), typeOfTheProof(proofType));

        HttpSession session = existingSession(request);
        ElevationError refusal = refusalOfTheUser(current, user, session);
        if (refusal != null) {
            return refuse(attempt, refusal);
        }
        String realPath = user.getLocalPath();
        JCRUserNode realNode = lookupByPath(realPath);
        if (isUnavailable(realNode)) {
            return refuse(attempt, ElevationError.NOT_ALLOWED);
        }
        // The policy comes before the proof: a user that no rule names never reaches a verifier,
        // so it cannot use this API to test a password or to add failures to a directory account,
        // and it does not learn which proofs this server can check.
        Optional<PolicyRule> rule = findRule(current, attempt);
        if (rule.isEmpty()) {
            return refuse(attempt, ElevationError.NOT_ALLOWED);
        }
        // A node of a cluster that cannot hear a revocation of the other nodes grants nothing.
        if (!allowsElevations()) {
            return refuse(attempt, ElevationError.CLUSTER_UNAVAILABLE);
        }
        ProofVerifier verifier = findVerifier(attempt.proof);
        if (verifier == null) {
            return refuse(attempt, ElevationError.PROOF_UNAVAILABLE);
        }
        long windowMillis = current.getAttemptWindowSeconds() * MILLIS_PER_SECOND;
        if (limiter.isBlocked(realPath, current.getMaxAttempts(), windowMillis)) {
            return refuse(attempt, ElevationError.THROTTLED);
        }
        Optional<Target> targetAccount = findTarget(attempt.targetName);
        if (targetAccount.isEmpty()) {
            return refuse(attempt, ElevationError.TARGET_UNAVAILABLE);
        }
        if (realPath.equals(targetAccount.get().path)) {
            return refuse(attempt, ElevationError.NOT_ALLOWED);
        }
        OptionalLong enrolledBefore = enrolledBefore(session, current);
        if (enrolledBefore.isEmpty()) {
            return refuse(attempt, ElevationError.NOT_SESSION_AUTHENTICATED);
        }
        // Each grant takes one of the budget of the user, on every node: a user who elevates and
        // ends again and again cannot fill the list of ended elevations alone. Taken before the
        // proof, so that grants at the same time cannot pass the budget; a refusal costs no attempt.
        OptionalLong reserved = revocation.reserveGrant(realPath, budgetWindowMillis(current));
        if (reserved.isEmpty()) {
            return refuse(attempt, ElevationError.ELEVATION_LIMIT);
        }
        ElevationResult result = checkTheProofAndGrantOrGiveBack(attempt, realNode, verifier, proofValue,
                new Grant(granting, epoch), new Granted(session, targetAccount.get(), rule.get(),
                        enrolledBefore.getAsLong()), reserved.getAsLong());
        if (result.isSuccess()) {
            ClusterElevations messages = cluster.get();
            if (messages != null) {
                messages.announceGranted(realPath);
            }
        }
        return result;
    }

    /**
     * Checks the proof and grants. The grant that the budget holds goes back on every exit that does not
     * grant, also when the verifier throws an {@link Error}, which this method does not catch.
     */
    private ElevationResult checkTheProofAndGrantOrGiveBack(Attempt attempt, JCRUserNode realNode,
            ProofVerifier verifier, String proofValue, Grant granting, Granted granted, long reservedAt) {
        boolean isGranted = false;
        try {
            ElevationResult result = checkTheProofAndGrant(attempt, realNode, verifier, proofValue, granting, granted);
            isGranted = result.isSuccess();
            return result;
        } finally {
            if (!isGranted) {
                revocation.cancelGrant(attempt.user.getLocalPath(), reservedAt);
            }
        }
    }

    /**
     * The window of the budget of grants: an ended elevation stays in the list until its expiry and a
     * margin, and the clocks of the nodes differ by up to another margin. So the ended elevations of
     * one user in the list never outnumber the grants of the budget.
     */
    static long budgetWindowMillis(SudoSettings current) {
        return current.getDurationSeconds() * MILLIS_PER_SECOND + 2 * CLOCK_TOLERANCE_MILLIS;
    }

    private ElevationResult checkTheProofAndGrant(Attempt attempt, JCRUserNode realNode, ProofVerifier verifier,
            String proofValue, Grant granting, Granted granted) {
        String realPath = attempt.user.getLocalPath();
        SudoSettings current = granting.state.settings;
        // The attempt is counted before the proof is checked; a proof that is accepted clears the
        // count. Proofs sent at the same time cannot all be checked.
        if (!limiter.tryAcquire(realPath, current.getMaxAttempts(),
                current.getAttemptWindowSeconds() * MILLIS_PER_SECOND)) {
            return refuse(attempt, ElevationError.THROTTLED);
        }
        if (!isProofValid(verifier, realNode, proofValue, granted.enrolledBefore)) {
            ClusterElevations messages = cluster.get();
            if (messages != null) {
                messages.announceFailure(realPath);
            }
            return refuse(attempt, ElevationError.PROOF_FAILED);
        }
        return grant(attempt, granted.session, granted.target, granted.rule, granting);
    }

    private ElevationResult grant(Attempt attempt, HttpSession session, Target target, PolicyRule rule,
            Grant granting) {
        JahiaUser user = attempt.user;
        SudoSettings current = granting.state.settings;
        long grantedAt = now();
        long expiresAt = grantedAt + current.getDurationSeconds() * MILLIS_PER_SECOND;
        Elevation elevation;
        try {
            elevation = new Elevation(user.getLocalPath(), target.path, grantedAt, expiresAt, rule.getId(),
                    attempt.proof, new Elevation.Stamp(granting.state.revision, granting.epoch));
        } catch (IllegalArgumentException e) {
            // A path with the separator of the record, for example: the record cannot hold it.
            LOGGER.debug("The elevation cannot be stored", e);
            SudoAudit.warn("sudo: GRANT_NOT_STORABLE user={} path={} target={} target-path={} the elevation cannot be"
                    + " written in a session record", user.getUsername(), user.getLocalPath(),
                    target.user.getUsername(), target.path);
            return refuse(attempt, ElevationError.NOT_ALLOWED);
        }
        try {
            // New privileges, new session identifier: an identifier that leaked before the
            // elevation gives no access to the elevated session. The attribute is set as a whole
            // value, never changed in place, so that a replicated session carries it.
            attempt.request.changeSessionId();
            session.setAttribute(SudoConstants.SESSION_ATTR_ELEVATION, elevation.encode());
        } catch (IllegalStateException e) {
            LOGGER.debug("The session ended while the elevation was granted", e);
            // The account was found: the entry names it, and not what the caller typed.
            Attempt forTheAccount = new Attempt(attempt.request, user, target.user.getUsername(), attempt.proof);
            return refuse(forTheAccount, ElevationError.NOT_SESSION_AUTHENTICATED);
        }
        limiter.reset(user.getLocalPath());
        SudoAudit.info("sudo: GRANTED user={} path={} target={} rule={} proof={} seconds={} ip={}",
                user.getUsername(), user.getLocalPath(), target.user.getUsername(), rule.getId(), attempt.proof,
                current.getDurationSeconds(), attempt.request.getRemoteAddr());
        securityEvents.get().elevationStarted(accountOf(user), new Account(target.user.getUsername(), target.path),
                rule.getId(), attempt.proof, current.getDurationSeconds(), attempt.request.getRemoteAddr());
        return ElevationResult.success(ElevationStatus.elevated(user.getUsername(), target.user.getUsername(),
                expiresAt, elevation.remainingSecondsAt(grantedAt)));
    }

    private ElevationResult refuse(Attempt attempt, ElevationError error) {
        auditRefusal(attempt, error);
        securityEvents.get().elevationRefused(attempt.user == null ? null : accountOf(attempt.user), startOf(attempt.targetName),
                knownProof(attempt.proof), error.name(), error == ElevationError.PROOF_FAILED, attempt.request.getRemoteAddr());
        return ElevationResult.refused(error, status(attempt.request));
    }

    /** The start of the target name that the user typed: a longer name is no account. */
    private static String startOf(String targetName) {
        return targetName == null || targetName.length() <= MAX_TARGET_LENGTH ? targetName
                : targetName.substring(0, MAX_TARGET_LENGTH);
    }

    /** The type of the proof when it exists. A caller can put the proof itself here by mistake. */
    private String knownProof(String proof) {
        return proof != null && findVerifier(proof) != null ? proof : "unknown";
    }

    /**
     * A refusal of a signed-in user is always written. A refusal with no user is bounded, and the
     * first line after the limit says how many the audit left out.
     */
    private void auditRefusal(Attempt attempt, ElevationError error) {
        JahiaUser user = attempt.user;
        Object[] values = {error, user == null ? null : user.getUsername(), user == null ? null : user.getLocalPath(),
                attempt.targetName, attempt.proof, attempt.request.getRemoteAddr()};
        if (user != null) {
            SudoAudit.warn(REFUSED_LINE, values);
            return;
        }
        long silenced = anonymousRefusalLines.admit();
        if (silenced == RateBudget.REFUSED) {
            return;
        }
        SudoAudit.warn(Silenced.format(REFUSED_LINE, silenced), Silenced.values(silenced, values));
    }

    private Optional<PolicyRule> findRule(SudoSettings current, Attempt attempt) {
        return attempt.targetName.length() > MAX_TARGET_LENGTH ? Optional.empty()
                : SudoPolicy.findRule(current.getRules(), attempt.user, attempt.targetName, attempt.proof,
                        membership);
    }

    /** @return the account to act as, when it exists and is not locked */
    private Optional<Target> findTarget(String targetName) {
        JCRUserNode node = lookupTarget(targetName);
        JahiaUser user = node == null || node.isAccountLocked() ? null : node.getJahiaUser();
        return user == null ? Optional.empty() : Optional.of(new Target(node.getPath(), user));
    }

    // ------------------------------------------------------------ resolve

    /**
     * Tells which account the current request must run as.
     *
     * @param request     the current request
     * @param sessionUser the user that the core read from the HTTP session
     * @return the valid elevation of the session, or empty; a record that is not valid any more is
     *         removed from the session
     */
    public Optional<ActiveElevation> resolve(HttpServletRequest request, JahiaUser sessionUser) {
        if (request == null || sessionUser == null) {
            return Optional.empty();
        }
        try {
            HttpSession session = request.getSession(false);
            Object stored = session == null ? null : session.getAttribute(SudoConstants.SESSION_ATTR_ELEVATION);
            return stored == null ? Optional.empty() : evaluate(session, sessionUser, stored);
        } catch (IllegalStateException e) {
            LOGGER.debug("The session ended while its elevation was read", e);
            return Optional.empty();
        }
    }

    private Optional<ActiveElevation> evaluate(HttpSession session, JahiaUser sessionUser, Object stored) {
        State valid = state.get();
        SudoSettings current = valid.settings;
        Optional<Elevation> decoded = stored instanceof String ? Elevation.decode((String) stored) : Optional.empty();
        if (!current.isEnabled() || decoded.isEmpty()) {
            return end(session, sessionUser, null, "disabled or unreadable");
        }
        Elevation elevation = decoded.get();
        String sessionUserPath = sessionUser.getLocalPath();
        if (!elevation.getRealUserPath().equals(sessionUserPath)) {
            endForAnotherSessionUser(session, sessionUser, elevation);
            return Optional.empty();
        }
        if (revocation.isEnded(elevation.getId())) {
            return refuseEnded(session, sessionUser, elevation, stored);
        }
        if (sessionUser.isRoot()) {
            return endOne(session, sessionUser, elevation, "root needs no elevation");
        }
        if (!allowsElevations()) {
            // The node cannot hear a revocation: it honours nothing, and keeps the record for the
            // nodes that can, and for itself once it hears them again.
            return Optional.empty();
        }
        // Revoked or expired: the epoch, the revision and the expiry refuse the record again if it comes back.
        long now = now();
        if (!valid.revision.equals(elevation.getGeneration()) || elevation.getEpoch() < revocation.current()) {
            return end(session, sessionUser, elevation, "revoked");
        }
        String ahead = whyAhead(elevation, now);
        if (ahead != null) {
            return endOne(session, sessionUser, elevation, ahead);
        }
        if (elevation.isExpiredAt(now)) {
            return end(session, sessionUser, elevation, "expired");
        }
        return checkAccounts(session, sessionUser, elevation, current);
    }

    /** The rule and both accounts: a later request could find them valid again, so an end here is remembered. */
    private Optional<ActiveElevation> checkAccounts(HttpSession session, JahiaUser sessionUser, Elevation elevation,
            SudoSettings current) {
        PolicyRule rule = current.getRules().stream()
                .filter(candidate -> candidate.getId().equals(elevation.getRuleId())).findFirst().orElse(null);
        if (rule == null || !SudoPolicy.matchesUser(rule, sessionUser, membership)) {
            return endOne(session, sessionUser, elevation, "no longer allowed by its rule");
        }
        // The core checks the account of each request too, but not on every path that runs the
        // authentication pipeline: an account that is locked or deleted loses its elevation here.
        if (isUnavailable(lookupByPath(elevation.getRealUserPath()))) {
            return endOne(session, sessionUser, elevation, "real user unavailable");
        }
        JCRUserNode targetNode = lookupByPath(elevation.getTargetUserPath());
        JahiaUser targetUser = targetNode == null || targetNode.isAccountLocked() ? null : targetNode.getJahiaUser();
        if (targetUser == null) {
            return endOne(session, sessionUser, elevation, "target unavailable");
        }
        return Optional.of(new ActiveElevation(elevation, targetUser));
    }

    /**
     * @return why the elevation was granted too far in the future of the clock of this node; null
     *         when it was not
     */
    private static String whyAhead(Elevation elevation, long now) {
        long ahead = elevation.getGrantedAt() - now;
        if (ahead > CLOCK_TOLERANCE_MILLIS) {
            return "granted " + ahead / MILLIS_PER_SECOND
                    + " s in the future of the clock of this node, more than the tolerance of "
                    + CLOCK_TOLERANCE_MILLIS / MILLIS_PER_SECOND + " s";
        }
        return null;
    }

    /** The session holds another user than the one that elevated. */
    private void endForAnotherSessionUser(HttpSession session, JahiaUser sessionUser, Elevation elevation) {
        String sessionUserPath = sessionUser.getLocalPath();
        if (elevation.getTargetUserPath().equals(sessionUserPath)) {
            // The session now holds the target account itself, without that account having
            // signed in: the elevated identity was stored in the session. Such a session must
            // not live on.
            SudoAudit.error("sudo: SESSION_INVALIDATED the session of {} holds its elevation target {}",
                    elevation.getRealUserPath(), sessionUserPath);
            rememberTheEnd(elevation);
            session.invalidate();
            securityEvents.get().sessionInvalidated(Account.ofPath(elevation.getRealUserPath()),
                    Account.ofPath(sessionUserPath), "the session holds the target account");
        } else {
            endOne(session, sessionUser, elevation, "session user changed");
        }
    }

    /** Ends one elevation before its expiry: every node remembers it, so that a later write cannot bring it back. */
    private Optional<ActiveElevation> endOne(HttpSession session, JahiaUser sessionUser, Elevation elevation,
            String reason) {
        rememberTheEnd(elevation);
        return end(session, sessionUser, elevation, reason);
    }

    /**
     * Remembers an elevation that the module ends one by one, and tells the other nodes. A list that
     * is full ends every elevation instead, on every node.
     */
    private void rememberTheEnd(Elevation elevation) {
        EndedElevation ended = elevation.ended();
        Revocation.Remember outcome = revocation.rememberEnded(ended, true);
        ClusterElevations messages = cluster.get();
        if (messages == null) {
            return;
        }
        if (outcome == Revocation.Remember.ADDED) {
            if (!messages.announceEnded(List.of(ended)) && messages.isClusterOn()) {
                // A cluster node writes a line for each end that did not leave, with a connection or without one.
                SudoAudit.warn("sudo: ENDED_NOT_ANNOUNCED path={} target={} the other nodes have not heard that this"
                        + " elevation ended", elevation.getRealUserPath(), elevation.getTargetUserPath());
            }
        } else if (outcome == Revocation.Remember.FULL) {
            messages.announceListFull();
        }
    }

    /**
     * The record of an elevation that the module ended before came back: a request carries a copy of
     * the session from before the end, or such a request wrote the session back after the end. The record is removed again, unless a new elevation took
     * its place meanwhile; the audit names it once.
     */
    private Optional<ActiveElevation> refuseEnded(HttpSession session, JahiaUser sessionUser, Elevation elevation,
            Object stored) {
        if (stored.equals(session.getAttribute(SudoConstants.SESSION_ATTR_ELEVATION))) {
            session.removeAttribute(SudoConstants.SESSION_ATTR_ELEVATION);
        }
        if (revocation.claimEndedAudit(elevation.getId())) {
            // A request that started before the end carries its copy of the session: this is normal
            // when a page sends requests in parallel, so the line is informative.
            SudoAudit.info("sudo: ENDED_ELEVATION_REFUSED user={} target={} the elevation was ended before; a request"
                    + " carried a copy of the session from before the end", sessionUser.getUsername(),
                    elevation.getTargetUserPath());
        }
        return Optional.empty();
    }

    private Optional<ActiveElevation> end(HttpSession session, JahiaUser sessionUser, Elevation elevation,
            String reason) {
        session.removeAttribute(SudoConstants.SESSION_ATTR_ELEVATION);
        SudoAudit.info("sudo: ENDED reason={} user={} target={}", reason, sessionUser.getUsername(),
                elevation == null ? null : elevation.getTargetUserPath());
        securityEvents.get().elevationEnded(idOf(elevation), realUserOf(elevation, sessionUser), targetOf(elevation),
                reason, null);
        return Optional.empty();
    }

    // ------------------------------------------------------------ status, drop, revoke

    /**
     * @return the state of the session of the request
     */
    public ElevationStatus status(HttpServletRequest request) {
        JahiaUser user = sessionUser(request);
        if (user == null) {
            return ElevationStatus.notElevated(null);
        }
        long now = now();
        return resolve(request, user)
                .map(active -> ElevationStatus.elevated(user.getUsername(), active.getTargetUser().getUsername(),
                        active.getElevation().getExpiresAt(), active.getElevation().remainingSecondsAt(now)))
                .orElseGet(() -> ElevationStatus.notElevated(user.getUsername()));
    }

    /**
     * Tells the real user of the session what an elevation can give: each target account that a
     * rule names for this user, with the types of proof of these rules. It reads the same rules as
     * {@link #elevate}, through the same policy, and leaves out a target that elevate refuses
     * whatever the proof (missing, locked, or the user itself). It checks no proof, counts no
     * attempt and writes no audit entry.
     * <p>
     * The answer is about the user that the HTTP session holds, so it stays the same during an
     * elevation. It is empty for an anonymous request, a request that did not sign in through an
     * HTTP session, root, a disabled module, an account that is locked or gone, and a user that no
     * rule names: such a user learns nothing about the rules nor about the proofs of the server.
     *
     * @return the targets, in the order of the rules; cannot be modified
     */
    public List<ElevationTarget> targets(HttpServletRequest request) {
        SudoSettings current = state.get().settings;
        JahiaUser user = sessionUser(request);
        if (!current.isEnabled() || user == null || user.isRoot() || existingSession(request) == null
                || isUnavailable(lookupByPath(user.getLocalPath()))) {
            return Collections.emptyList();
        }
        List<ElevationTarget> targets = new ArrayList<>();
        SudoPolicy.grantsFor(current.getRules(), user, membership).forEach((target, proofs) -> {
            if (isReachable(target, user.getLocalPath())) {
                List<ProofOption> options = new ArrayList<>();
                proofs.forEach(proof -> options.add(new ProofOption(proof, findVerifier(proof) != null)));
                targets.add(new ElevationTarget(target, current.getDurationSeconds(), options));
            }
        });
        return Collections.unmodifiableList(targets);
    }

    /**
     * @return false for a target that elevate refuses whatever the proof: a name too long, an
     *         account that is missing or locked, or the real user itself
     */
    private boolean isReachable(String targetName, String realPath) {
        if (targetName.length() > MAX_TARGET_LENGTH) {
            return false;
        }
        Optional<Target> account = findTarget(targetName);
        return account.isPresent() && !account.get().path.equals(realPath);
    }

    /**
     * Ends the elevation of the session of the request. Harmless when there is none.
     */
    public ElevationResult drop(HttpServletRequest request) {
        JahiaUser user = sessionUser(request);
        try {
            HttpSession session = request.getSession(false);
            Object stored = session == null ? null : session.getAttribute(SudoConstants.SESSION_ATTR_ELEVATION);
            if (stored != null) {
                // Remembered and told before the record goes: a request of the same session that
                // read it before can write it back afterwards.
                Optional<Elevation> dropped = stored instanceof String ? Elevation.decode((String) stored)
                        : Optional.empty();
                dropped.ifPresent(this::rememberTheEnd);
                session.removeAttribute(SudoConstants.SESSION_ATTR_ELEVATION);
                SudoAudit.info("sudo: DROPPED user={} ip={}", user == null ? null : user.getUsername(),
                        request.getRemoteAddr());
                securityEvents.get().elevationEnded(idOf(dropped.orElse(null)),
                        realUserOf(dropped.orElse(null), user), targetOf(dropped.orElse(null)), "ended by the user", request.getRemoteAddr());
            }
        } catch (IllegalStateException e) {
            LOGGER.debug("The session ended before its elevation was dropped", e);
        }
        return ElevationResult.success(ElevationStatus.notElevated(user == null ? null : user.getUsername()));
    }

    /**
     * Ends every elevation, on every node of a cluster: the other nodes get the new epoch of this
     * node. Each record is removed from its session at the next request of that session. Each user
     * gets its budget of grants back, on this node and on every node that hears the revocation
     * itself. A node that learns the new epoch another way first, from the periodic epoch for
     * example, ends the elevations and keeps its budgets until the end of their window. In a
     * cluster, it waits a few seconds for the nodes that this node heard lately to acknowledge it.
     *
     * @return which nodes the revocation reached, and whether this node kept it for its next start
     */
    public RevocationReport revokeAll() {
        ClusterElevations messages = cluster.get();
        long epoch;
        boolean kept;
        boolean announced;
        Set<String> expected;
        synchronized (this) {
            epoch = revocation.revoke(state.get().revision);
            kept = revocation.isKept();
            if (messages == null || !messages.isClusterOn()) {
                auditRevokedHere(kept);
                return reported(new RevocationReport(RevocationReach.THIS_SERVER, kept, List.of(), List.of()));
            }
            expected = messages.recentNodes();
            messages.expectAcks(epoch);
            announced = messages.announceEpoch(epoch, EpochReason.REVOKE);
            if (!announced) {
                auditRevokedHereOnly(messages.nodeId(), kept);
                return reported(new RevocationReport(RevocationReach.THIS_NODE_ONLY, kept, List.of(),
                        List.copyOf(expected)));
            }
        }
        // Outside the lock: the answers come on the threads of the cluster.
        List<String> acknowledged = messages.awaitAcks(expected);
        List<String> silent = new ArrayList<>(expected);
        silent.removeAll(acknowledged);
        auditRevokedEverywhere(messages.nodeId(), acknowledged, silent, kept);
        return reported(new RevocationReport(RevocationReach.EVERY_NODE, kept, acknowledged, silent));
    }

    /** Posts the revocation. It is complete when the node kept it and no known node is silent. */
    private RevocationReport reported(RevocationReport report) {
        boolean isComplete = report.isKept() && report.getSilent().isEmpty()
                && report.getReach() != RevocationReach.THIS_NODE_ONLY;
        securityEvents.get().allElevationsEnded(report.getReach().name(), report.isKept(), report.getSilent().size(),
                isComplete);
        return report;
    }

    private static Account accountOf(JahiaUser user) {
        return new Account(user.getUsername(), user.getLocalPath());
    }

    private static String idOf(Elevation elevation) {
        return elevation == null ? null : elevation.getId();
    }

    /** The user who elevated. The session can hold another user since then, who had no elevation. */
    private static Account realUserOf(Elevation elevation, JahiaUser sessionUser) {
        if (elevation != null && (sessionUser == null
                || !elevation.getRealUserPath().equals(sessionUser.getLocalPath()))) {
            return Account.ofPath(elevation.getRealUserPath());
        }
        return sessionUser == null ? null : accountOf(sessionUser);
    }

    private static Account targetOf(Elevation elevation) {
        return elevation == null ? null : Account.ofPath(elevation.getTargetUserPath());
    }

    private static final String KEPT_FIELD = " kept=false";

    private static void auditRevokedHere(boolean kept) {
        String line = "sudo: REVOKED_ALL every elevation is ended";
        if (kept) {
            SudoAudit.warn(line);
        } else {
            SudoAudit.warn(line + KEPT_FIELD);
        }
    }

    private static void auditRevokedHereOnly(String node, boolean kept) {
        String line = "sudo: REVOKED_ALL via=command node={} every elevation of this node is ended; the other nodes"
                + " were not told";
        if (kept) {
            SudoAudit.warn(line, node);
        } else {
            SudoAudit.warn(line + KEPT_FIELD, node);
        }
    }

    private static void auditRevokedEverywhere(String node, List<String> acknowledged, List<String> silent,
            boolean kept) {
        String line = "sudo: REVOKED_ALL via=command node={} every elevation is ended; the other nodes are told"
                + " acknowledged={} silent={}";
        if (kept) {
            SudoAudit.warn(line, node, SudoAudit.list(acknowledged), SudoAudit.list(silent));
        } else {
            SudoAudit.warn(line + KEPT_FIELD, node, SudoAudit.list(acknowledged), SudoAudit.list(silent));
        }
    }

    /** Replaces how long a revocation waits for the answers of the other nodes; for tests. */
    void setAckWaitMillis(long millis) {
        ClusterElevations messages = cluster.get();
        if (messages != null) {
            messages.setAckWaitMillis(millis);
        }
    }

    /**
     * The direct login of root that applies now. With deny and no allowed address, root is reached
     * through an elevation only: while this node of a cluster cannot hear the other nodes, it grants
     * no elevation, so deny is ignored, as when no rule reaches root, and the audit says so. With
     * allowed addresses, root can still sign in from them: deny is kept in every state.
     *
     * @return the settings of the direct login of root that the valve and the filter apply
     */
    public RootLoginSettings getRootLogin() {
        RootLoginSettings configured = getSettings().getRootLogin();
        ClusterElevations messages = cluster.get();
        if (configured.opensWhileUnavailable() && messages != null && messages.state() == ClusterState.UNAVAILABLE) {
            return RootLoginSettings.open();
        }
        return configured;
    }

    /** @return whether this node can hear the other nodes of a cluster */
    public ClusterState getClusterState() {
        ClusterElevations messages = cluster.get();
        return messages == null ? ClusterState.SINGLE_SERVER : messages.state();
    }

    /** @return true when this node may grant and honour elevations: a single server, or a node that hears the others */
    private boolean allowsElevations() {
        ClusterElevations messages = cluster.get();
        return messages == null || messages.allowsElevations();
    }

    // ------------------------------------------------------------ helpers

    private long now() {
        return clock.get().getAsLong();
    }

    /** What an elevation is granted under, and checked against. Immutable. */
    private static final class State {
        private final SudoSettings settings;
        private final String revision;

        private State(SudoSettings settings, String revision) {
            this.settings = settings;
            this.revision = revision;
        }
    }

    /** The settings and the revocation epoch that a grant read before the proof. Immutable. */
    private static final class Grant {
        private final State state;
        private final long epoch;

        private Grant(State state, long epoch) {
            this.state = state;
            this.epoch = epoch;
        }
    }

    /** What a valid proof grants: the session, the account to act as, the rule and the age of the factors. Immutable. */
    private static final class Granted {
        private final HttpSession session;
        private final Target target;
        private final PolicyRule rule;
        private final long enrolledBefore;

        private Granted(HttpSession session, Target target, PolicyRule rule, long enrolledBefore) {
            this.session = session;
            this.target = target;
            this.rule = rule;
            this.enrolledBefore = enrolledBefore;
        }
    }

    /** What a caller asks for: who asks, for which account and with which type of proof. Immutable. */
    private static final class Attempt {
        private final HttpServletRequest request;
        private final JahiaUser user;
        private final String targetName;
        private final String proof;

        private Attempt(HttpServletRequest request, JahiaUser user, String targetName, String proof) {
            this.request = request;
            this.user = user;
            this.targetName = targetName;
            this.proof = proof;
        }
    }

    /** The account to act as. Immutable. */
    private static final class Target {
        private final String path;
        private final JahiaUser user;

        private Target(String path, JahiaUser user) {
            this.path = path;
            this.user = user;
        }
    }

    /** @return the type of the proof; the password when the caller names none */
    private static String typeOfTheProof(String proofType) {
        return isBlank(proofType) ? SudoConstants.PROOF_PASSWORD : proofType.trim().toLowerCase(Locale.ROOT);
    }

    /** @return the name of the account to act as; root when the caller names none */
    private static String nameOfTheTarget(String target) {
        return isBlank(target) ? SudoConstants.ROOT_TARGET : target.trim();
    }

    private static boolean isUnavailable(JCRUserNode node) {
        return node == null || node.isAccountLocked();
    }

    private static boolean isBlank(String value) {
        return value == null || value.trim().isEmpty();
    }

    private static JahiaUser sessionUser(HttpServletRequest request) {
        Object user = request.getAttribute(SudoConstants.REQUEST_ATTR_SESSION_USER);
        return user instanceof JahiaUser ? (JahiaUser) user : null;
    }

    private static HttpSession existingSession(HttpServletRequest request) {
        try {
            return request.getSession(false);
        } catch (IllegalStateException e) {
            return null;
        }
    }

    private ProofVerifier findVerifier(String proof) {
        if (proof.length() > MAX_PROOF_TYPE_LENGTH) {
            return null;
        }
        return verifiers.stream().filter(verifier -> proof.equals(verifier.getType())).findFirst().orElse(null);
    }

    /**
     * The instant before which the means of a proof must have been enrolled. Whoever holds the
     * session can enroll an authenticator of their own inside it, so it must be older than the
     * session. A new sign-in must not be enough to make it count, so it must also have the
     * minimum age of the configuration. The older of the two instants applies.
     *
     * @return empty when the session ended meanwhile
     */
    private OptionalLong enrolledBefore(HttpSession session, SudoSettings current) {
        try {
            long minimumAge = now() - current.getFactorMinAgeSeconds() * MILLIS_PER_SECOND;
            return OptionalLong.of(Math.min(session.getCreationTime(), minimumAge));
        } catch (IllegalStateException e) {
            LOGGER.debug("The session ended before the proof was checked", e);
            return OptionalLong.empty();
        }
    }

    private static boolean isProofValid(ProofVerifier verifier, JCRUserNode user, String value, long enrolledBefore) {
        if (value == null || value.isEmpty() || value.length() > MAX_PROOF_VALUE_LENGTH) {
            return false;
        }
        try {
            return verifier.verify(user, value, enrolledBefore);
        } catch (RuntimeException | LinkageError e) {
            // A class that cannot load (an optional package of another module) is a wrong proof, not a crash.
            LOGGER.warn("The {} proof could not be checked: treated as wrong", verifier.getType(), e);
            return false;
        }
    }

    private JCRUserNode lookupByPath(String path) {
        JahiaUserManagerService manager = userManager.get();
        return manager == null || path == null ? null : manager.lookupUserByPath(path);
    }

    private JCRUserNode lookupTarget(String targetName) {
        JahiaUserManagerService manager = userManager.get();
        if (manager == null) {
            return null;
        }
        return SudoConstants.ROOT_TARGET.equals(targetName) ? manager.lookupRootUser() : manager.lookupUser(targetName);
    }

    private boolean isMemberOfGroup(JahiaUser user, String groupName, String siteKey) {
        JahiaGroupManagerService manager = groupManager.get();
        if (manager == null) {
            return false;
        }
        String path = user.getLocalPath();
        String userSite = null;
        if (path != null && path.startsWith(SITES_ROOT)) {
            int end = path.indexOf('/', SITES_ROOT.length());
            userSite = end < 0 ? null : path.substring(SITES_ROOT.length(), end);
        }
        return manager.isMember(user.getUsername(), userSite, groupName, siteKey);
    }
}
