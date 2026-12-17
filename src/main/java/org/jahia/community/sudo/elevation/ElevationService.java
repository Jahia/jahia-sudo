package org.jahia.community.sudo.elevation;

import org.jahia.community.sudo.SudoConstants;
import org.jahia.community.sudo.audit.SudoAudit;
import org.jahia.community.sudo.config.SudoSettings;
import org.jahia.community.sudo.policy.GroupMembership;
import org.jahia.community.sudo.policy.PolicyRule;
import org.jahia.community.sudo.policy.SudoPolicy;
import org.jahia.community.sudo.proof.ProofVerifier;
import org.jahia.community.sudo.throttle.AttemptLimiter;
import org.jahia.services.content.decorator.JCRUserNode;
import org.jahia.services.usermanager.JahiaGroupManagerService;
import org.jahia.services.usermanager.JahiaUser;
import org.jahia.services.usermanager.JahiaUserManagerService;
import org.osgi.service.component.annotations.Activate;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Modified;
import org.osgi.service.component.annotations.Reference;
import org.osgi.service.component.annotations.ReferenceCardinality;
import org.osgi.service.component.annotations.ReferencePolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpSession;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.LongSupplier;

/**
 * Grants, checks and ends elevations.
 * <p>
 * An elevation lives in the HTTP session only, as one string attribute. Nothing is written to the
 * JCR, so nothing is replicated across a cluster: the session of the user holds the user, and each
 * request is run as the target account for its own duration by the servlet filter.
 * <p>
 * Every doubt ends an elevation: a record that cannot be read, a user that left the group of its
 * rule, a target that is gone. Ending an elevation never ends the session of the user.
 */
@Component(service = ElevationService.class, immediate = true, configurationPid = SudoConstants.CONFIG_PID)
public class ElevationService {

    private static final Logger LOGGER = LoggerFactory.getLogger(ElevationService.class);
    private static final long MILLIS_PER_SECOND = 1000L;
    private static final int MAX_PROOF_TYPE_LENGTH = 32;
    private static final int MAX_PROOF_VALUE_LENGTH = 1024;
    private static final int MAX_TARGET_LENGTH = 255;
    private static final String SITES_ROOT = "/sites/";

    private final List<ProofVerifier> verifiers = new CopyOnWriteArrayList<>();
    private final AttemptLimiter limiter = new AttemptLimiter(this::now);
    private final GroupMembership membership = this::isMemberOfGroup;

    private volatile LongSupplier clock = System::currentTimeMillis;
    /** The settings and the generation change together, so they are read together. */
    private volatile State state = new State(SudoSettings.disabled(), newGeneration());
    private volatile JahiaUserManagerService userManager;
    private volatile JahiaGroupManagerService groupManager;

    // ------------------------------------------------------------ wiring

    @Reference
    public void setUserManager(JahiaUserManagerService userManager) {
        this.userManager = userManager;
    }

    @Reference
    public void setGroupManager(JahiaGroupManagerService groupManager) {
        this.groupManager = groupManager;
    }

    @Reference(cardinality = ReferenceCardinality.MULTIPLE, policy = ReferencePolicy.DYNAMIC)
    public void addVerifier(ProofVerifier verifier) {
        verifiers.add(verifier);
    }

    public void removeVerifier(ProofVerifier verifier) {
        verifiers.remove(verifier);
    }

    /** Replaces the clock; for tests. */
    public void setClock(LongSupplier clock) {
        this.clock = clock;
    }

    /**
     * Reads the configuration. A change of the configuration ends every elevation: the policy that
     * granted them may not allow them any more.
     *
     * @param properties properties of the OSGi configuration
     */
    @Activate
    @Modified
    public synchronized void configure(Map<String, Object> properties) {
        SudoSettings read = SudoSettings.fromProperties(properties);
        state = new State(read, newGeneration());
        read.getWarnings().forEach(warning -> LOGGER.warn("Sudo configuration: {}", warning));
        LOGGER.info("Sudo is {} with {} rule(s); an elevation lasts {} s; every earlier elevation is ended",
                read.isEnabled() ? "enabled" : "disabled", read.getRules().size(), read.getDurationSeconds());
        if (read.getRootLogin().isDenied()) {
            LOGGER.info("The direct login of root is denied, except from {} allowed address(es);"
                    + " root is reached through an elevation", read.getRootLogin().getAllowedIps().getEntries().size());
        }
        if (read.isEnabled() && read.getRules().isEmpty()) {
            LOGGER.info("Sudo has no rule: nobody can elevate. Add rule.<id>.users or rule.<id>.groups to {}.cfg",
                    SudoConstants.CONFIG_PID);
        }
    }

    public SudoSettings getSettings() {
        return state.settings;
    }

    /** @return the types of proof that can be checked now */
    public List<String> getProofTypes() {
        List<String> types = new ArrayList<>();
        verifiers.forEach(verifier -> types.add(verifier.getType()));
        return types;
    }

    // ------------------------------------------------------------ elevate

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
        // meanwhile must win, so the elevation carries the generation of the rules that granted it.
        State granting = state;
        SudoSettings current = granting.settings;
        String grantGeneration = granting.generation;
        String proof = isBlank(proofType) ? SudoConstants.PROOF_PASSWORD : proofType.trim().toLowerCase(Locale.ROOT);
        String targetName = isBlank(target) ? SudoConstants.ROOT_TARGET : target.trim();
        JahiaUser user = sessionUser(request);

        if (!current.isEnabled()) {
            return refuse(request, user, ElevationError.DISABLED, targetName, proof);
        }
        HttpSession session = existingSession(request);
        if (user == null || session == null) {
            return refuse(request, user, ElevationError.NOT_SESSION_AUTHENTICATED, targetName, proof);
        }
        if (user.isRoot()) {
            return refuse(request, user, ElevationError.ALREADY_ROOT, targetName, proof);
        }
        String realPath = user.getLocalPath();
        JCRUserNode realNode = lookupByPath(realPath);
        if (realNode == null || realNode.isAccountLocked()) {
            return refuse(request, user, ElevationError.NOT_ALLOWED, targetName, proof);
        }
        // The policy comes before the proof: a user that no rule names never reaches a verifier,
        // so it cannot use this API to test a password or to add failures to a directory account,
        // and it does not learn which proofs this server can check.
        Optional<PolicyRule> rule = targetName.length() > MAX_TARGET_LENGTH ? Optional.empty()
                : SudoPolicy.findRule(current.getRules(), user, targetName, proof, membership);
        if (rule.isEmpty()) {
            return refuse(request, user, ElevationError.NOT_ALLOWED, targetName, proof);
        }
        ProofVerifier verifier = findVerifier(proof);
        if (verifier == null) {
            return refuse(request, user, ElevationError.PROOF_UNAVAILABLE, targetName, proof);
        }
        long windowMillis = current.getAttemptWindowSeconds() * MILLIS_PER_SECOND;
        if (limiter.isBlocked(realPath, current.getMaxAttempts(), windowMillis)) {
            return refuse(request, user, ElevationError.THROTTLED, targetName, proof);
        }
        JCRUserNode targetNode = lookupTarget(targetName);
        JahiaUser targetUser = targetNode == null || targetNode.isAccountLocked() ? null : targetNode.getJahiaUser();
        if (targetUser == null) {
            return refuse(request, user, ElevationError.TARGET_UNAVAILABLE, targetName, proof);
        }
        if (realPath.equals(targetNode.getPath())) {
            return refuse(request, user, ElevationError.NOT_ALLOWED, targetName, proof);
        }
        OptionalLong enrolledBefore = enrolledBefore(session, current);
        if (enrolledBefore.isEmpty()) {
            return refuse(request, user, ElevationError.NOT_SESSION_AUTHENTICATED, targetName, proof);
        }
        // The attempt is counted before the proof is checked; a proof that is accepted clears the
        // count. Proofs sent at the same time cannot all be checked.
        if (!limiter.tryAcquire(realPath, current.getMaxAttempts(), windowMillis)) {
            return refuse(request, user, ElevationError.THROTTLED, targetName, proof);
        }
        if (!isProofValid(verifier, realNode, proofValue, enrolledBefore.getAsLong())) {
            return refuse(request, user, ElevationError.PROOF_FAILED, targetName, proof);
        }
        return grant(request, session, user, targetNode.getPath(), targetUser, rule.get(), proof, grantGeneration,
                current);
    }

    private ElevationResult grant(HttpServletRequest request, HttpSession session, JahiaUser user, String targetPath,
            JahiaUser targetUser, PolicyRule rule, String proof, String grantGeneration, SudoSettings current) {
        long grantedAt = now();
        long expiresAt = grantedAt + current.getDurationSeconds() * MILLIS_PER_SECOND;
        Elevation elevation = new Elevation(user.getLocalPath(), targetPath, grantedAt, expiresAt, rule.getId(), proof,
                grantGeneration);
        try {
            // New privileges, new session identifier: an identifier that leaked before the
            // elevation gives no access to the elevated session.
            request.changeSessionId();
            session.setAttribute(SudoConstants.SESSION_ATTR_ELEVATION, elevation.encode());
        } catch (IllegalStateException e) {
            LOGGER.debug("The session ended while the elevation was granted", e);
            return refuse(request, user, ElevationError.NOT_SESSION_AUTHENTICATED, targetUser.getUsername(), proof);
        }
        limiter.reset(user.getLocalPath());
        SudoAudit.LOG.info("sudo: GRANTED user={} path={} target={} rule={} proof={} seconds={} ip={}",
                SudoAudit.clean(user.getUsername()), SudoAudit.clean(user.getLocalPath()),
                SudoAudit.clean(targetUser.getUsername()), rule.getId(), proof, current.getDurationSeconds(),
                SudoAudit.clean(request.getRemoteAddr()));
        return ElevationResult.success(ElevationStatus.elevated(user.getUsername(), targetUser.getUsername(),
                expiresAt, elevation.remainingSecondsAt(grantedAt)));
    }

    private ElevationResult refuse(HttpServletRequest request, JahiaUser user, ElevationError error, String target,
            String proof) {
        SudoAudit.LOG.warn("sudo: REFUSED reason={} user={} path={} target={} proof={} ip={}", error,
                SudoAudit.clean(user == null ? null : user.getUsername()),
                SudoAudit.clean(user == null ? null : user.getLocalPath()), SudoAudit.clean(target),
                SudoAudit.clean(proof), SudoAudit.clean(request.getRemoteAddr()));
        return ElevationResult.refused(error, status(request));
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
        State valid = state;
        SudoSettings current = valid.settings;
        Optional<Elevation> decoded = stored instanceof String ? Elevation.decode((String) stored) : Optional.empty();
        if (!current.isEnabled() || decoded.isEmpty()) {
            return end(session, sessionUser, null, "disabled or unreadable");
        }
        Elevation elevation = decoded.get();
        String sessionUserPath = sessionUser.getLocalPath();
        if (!elevation.getRealUserPath().equals(sessionUserPath)) {
            if (elevation.getTargetUserPath().equals(sessionUserPath)) {
                // The session now holds the target account itself, without that account having
                // signed in: the elevated identity was stored in the session. Such a session must
                // not live on.
                SudoAudit.LOG.error("sudo: SESSION_INVALIDATED the session of {} holds its elevation target {}",
                        SudoAudit.clean(elevation.getRealUserPath()), SudoAudit.clean(sessionUserPath));
                session.invalidate();
                return Optional.empty();
            }
            return end(session, sessionUser, elevation, "session user changed");
        }
        if (sessionUser.isRoot()) {
            return end(session, sessionUser, elevation, "root needs no elevation");
        }
        if (!valid.generation.equals(elevation.getGeneration())) {
            return end(session, sessionUser, elevation, "revoked");
        }
        if (elevation.isExpiredAt(now())) {
            return end(session, sessionUser, elevation, "expired");
        }
        PolicyRule rule = current.getRules().stream()
                .filter(candidate -> candidate.getId().equals(elevation.getRuleId())).findFirst().orElse(null);
        if (rule == null || !SudoPolicy.matchesUser(rule, sessionUser, membership)) {
            return end(session, sessionUser, elevation, "no longer allowed by its rule");
        }
        // The core checks the account of each request too, but not on every path that runs the
        // authentication pipeline: an account that is locked or deleted loses its elevation here.
        JCRUserNode realNode = lookupByPath(elevation.getRealUserPath());
        if (realNode == null || realNode.isAccountLocked()) {
            return end(session, sessionUser, elevation, "real user unavailable");
        }
        JCRUserNode targetNode = lookupByPath(elevation.getTargetUserPath());
        JahiaUser targetUser = targetNode == null || targetNode.isAccountLocked() ? null : targetNode.getJahiaUser();
        if (targetUser == null) {
            return end(session, sessionUser, elevation, "target unavailable");
        }
        return Optional.of(new ActiveElevation(elevation, targetUser));
    }

    private Optional<ActiveElevation> end(HttpSession session, JahiaUser sessionUser, Elevation elevation,
            String reason) {
        session.removeAttribute(SudoConstants.SESSION_ATTR_ELEVATION);
        SudoAudit.LOG.info("sudo: ENDED reason=\"{}\" user={} target={}", reason,
                SudoAudit.clean(sessionUser.getUsername()),
                SudoAudit.clean(elevation == null ? null : elevation.getTargetUserPath()));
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
     * Ends the elevation of the session of the request. Harmless when there is none.
     */
    public ElevationResult drop(HttpServletRequest request) {
        JahiaUser user = sessionUser(request);
        try {
            HttpSession session = request.getSession(false);
            if (session != null && session.getAttribute(SudoConstants.SESSION_ATTR_ELEVATION) != null) {
                session.removeAttribute(SudoConstants.SESSION_ATTR_ELEVATION);
                SudoAudit.LOG.info("sudo: DROPPED user={} ip={}",
                        SudoAudit.clean(user == null ? null : user.getUsername()),
                        SudoAudit.clean(request.getRemoteAddr()));
            }
        } catch (IllegalStateException e) {
            LOGGER.debug("The session ended before its elevation was dropped", e);
        }
        return ElevationResult.success(ElevationStatus.notElevated(user == null ? null : user.getUsername()));
    }

    /**
     * Ends every elevation that this cluster node granted. Each record is removed from its session
     * at the next request of that session.
     */
    public synchronized void revokeAll() {
        state = new State(state.settings, newGeneration());
        SudoAudit.LOG.warn("sudo: REVOKED_ALL every elevation granted by this node is ended");
    }

    // ------------------------------------------------------------ helpers

    private long now() {
        return clock.getAsLong();
    }

    /** What an elevation is granted under, and checked against. Immutable. */
    private static final class State {
        private final SudoSettings settings;
        private final String generation;

        private State(SudoSettings settings, String generation) {
            this.settings = settings;
            this.generation = generation;
        }
    }

    private static String newGeneration() {
        return UUID.randomUUID().toString();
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
        } catch (RuntimeException e) {
            LOGGER.warn("The {} proof could not be checked: treated as wrong", verifier.getType(), e);
            return false;
        }
    }

    private JCRUserNode lookupByPath(String path) {
        JahiaUserManagerService manager = userManager;
        return manager == null || path == null ? null : manager.lookupUserByPath(path);
    }

    private JCRUserNode lookupTarget(String targetName) {
        JahiaUserManagerService manager = userManager;
        if (manager == null) {
            return null;
        }
        return SudoConstants.ROOT_TARGET.equals(targetName) ? manager.lookupRootUser() : manager.lookupUser(targetName);
    }

    private boolean isMemberOfGroup(JahiaUser user, String groupName, String siteKey) {
        JahiaGroupManagerService manager = groupManager;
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
