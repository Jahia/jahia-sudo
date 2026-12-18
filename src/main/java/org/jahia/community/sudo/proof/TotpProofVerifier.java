package org.jahia.community.sudo.proof;

import org.jahia.modules.upa.mfa.extensions.MfaStepUpVerifier;
import org.jahia.services.content.decorator.JCRUserNode;
import org.jahia.services.usermanager.JahiaUserManagerService;
import org.osgi.service.component.annotations.Component;
import org.osgi.service.component.annotations.Reference;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The proof for users who have no password in Jahia (single sign-on), or for a stronger rule: a
 * one-time code from the authenticator app of the user, checked by the MFA modules.
 * <p>
 * This component only exists while the TOTP bundle of the MFA modules provides its step-up
 * service. Without it, the {@code totp} proof is simply not available and the rest of the module
 * works as before.
 * <p>
 * Each accepted code costs one write in the JCR, done by the MFA module: it records the code as
 * used so that it cannot be replayed. The password proof writes nothing.
 * <p>
 * A signed-in user who has no authenticator can enroll one with no other proof than the session.
 * The MFA module therefore refuses an authenticator that was enrolled at or after the instant
 * that the elevation service gives. This makes the proof worth more than the session, and it does
 * not make it worth a password: an authenticator that somebody enrolled long ago still passes.
 */
@Component(service = ProofVerifier.class)
public class TotpProofVerifier implements ProofVerifier {

    static final String TYPE = "totp";

    private static final Logger LOGGER = LoggerFactory.getLogger(TotpProofVerifier.class);
    private static final String GLOBAL_USERS_ROOT = "/users/";

    private MfaStepUpVerifier stepUpVerifier;
    private JahiaUserManagerService userManager;

    @Reference(target = "(" + MfaStepUpVerifier.FACTOR_TYPE_PROPERTY + "=" + TYPE + ")")
    public void setStepUpVerifier(MfaStepUpVerifier stepUpVerifier) {
        this.stepUpVerifier = stepUpVerifier;
    }

    @Reference
    public void setUserManager(JahiaUserManagerService userManager) {
        this.userManager = userManager;
    }

    @Override
    public String getType() {
        return TYPE;
    }

    @Override
    public boolean verify(JCRUserNode user, String value, long enrolledBefore) {
        if (user == null || value == null || value.isEmpty()) {
            return false;
        }
        String name = user.getName();
        if (!isTheGlobalUserOfThatName(user, name)) {
            LOGGER.warn("TOTP proof refused: the MFA modules hold no factor for this kind of user");
            return false;
        }
        try {
            return stepUpVerifier.verifyAndConsume(name, value, enrolledBefore);
        } catch (RuntimeException | LinkageError e) {
            // A linkage error: the MFA bundle was removed, or it has another version of the
            // interface. The import of its package is optional, so this can happen at any time.
            LOGGER.warn("The one-time code of the user could not be checked: treated as wrong", e);
            return false;
        }
    }

    /**
     * The MFA modules find a user by name, among global users only. The code must be checked
     * against the device of the very user that is signed in, so the name has to lead back to that
     * user: not to a global user that shares the name of a site user, and not to a user of another
     * provider that shares the name.
     */
    private boolean isTheGlobalUserOfThatName(JCRUserNode user, String name) {
        String path = user.getPath();
        if (name == null || path == null || !path.startsWith(GLOBAL_USERS_ROOT)) {
            return false;
        }
        JCRUserNode resolved = userManager.lookupUser(name);
        return resolved != null && path.equals(resolved.getPath());
    }
}
