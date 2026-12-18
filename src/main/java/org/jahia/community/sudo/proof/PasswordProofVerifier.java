package org.jahia.community.sudo.proof;

import org.jahia.community.sudo.SudoConstants;
import org.jahia.services.content.decorator.JCRUserNode;
import org.jahia.services.content.interceptor.UserPasswordUpdateInterceptor;
import org.jahia.settings.SettingsBean;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The proof of sudo itself: the user types their own password again.
 * <p>
 * The check goes through the user node, so it works for every user provider: the JCR compares
 * with the stored hash, and an external provider such as LDAP does its own check (a bind).
 * <p>
 * A password only proves more than the session while the session cannot choose it. Jahia asks
 * for the current password before it sets a new one, unless an operator switched that off with
 * {@code jahia.user.passwordUpdate.currentPasswordRequired = false}. In that case this proof is
 * refused for every user.
 */
@Component(service = ProofVerifier.class)
public class PasswordProofVerifier implements ProofVerifier {

    private static final Logger LOGGER = LoggerFactory.getLogger(PasswordProofVerifier.class);

    @Override
    public String getType() {
        return SudoConstants.PROOF_PASSWORD;
    }

    @Override
    public boolean verify(JCRUserNode user, String value, long enrolledBefore) {
        if (user == null || value == null || value.isEmpty()) {
            return false;
        }
        if (!isTheCurrentPasswordRequiredToSetANewOne()) {
            LOGGER.warn("Password proof refused: Jahia lets a user set a new password without the current one"
                    + " (jahia.user.passwordUpdate.currentPasswordRequired), so a password proves no more than"
                    + " the session");
            return false;
        }
        try {
            return user.verifyPassword(value);
        } catch (RuntimeException e) {
            LOGGER.warn("The password of the user could not be checked: treated as wrong", e);
            return false;
        } finally {
            // When Jahia requires the previous password to change a password, a successful check
            // authorizes such a change for the rest of the thread. This check is not about changing
            // a password, so the authorization is withdrawn at once.
            UserPasswordUpdateInterceptor.clearPasswordUpdateAuthorization();
        }
    }

    private static boolean isTheCurrentPasswordRequiredToSetANewOne() {
        SettingsBean settings = SettingsBean.getInstance();
        return settings != null && settings.isUserPasswordUpdateRequiringPreviousPassword();
    }
}
