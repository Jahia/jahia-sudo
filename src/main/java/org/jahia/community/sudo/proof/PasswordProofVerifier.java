package org.jahia.community.sudo.proof;

import org.jahia.community.sudo.SudoConstants;
import org.jahia.services.content.decorator.JCRUserNode;
import org.jahia.services.content.interceptor.UserPasswordUpdateInterceptor;
import org.osgi.service.component.annotations.Component;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The proof of sudo itself: the user types their own password again.
 * <p>
 * The check goes through the user node, so it works for every user provider: the JCR compares
 * with the stored hash, and an external provider such as LDAP does its own check (a bind).
 */
@Component(service = ProofVerifier.class)
public class PasswordProofVerifier implements ProofVerifier {

    private static final Logger LOGGER = LoggerFactory.getLogger(PasswordProofVerifier.class);

    @Override
    public String getType() {
        return SudoConstants.PROOF_PASSWORD;
    }

    @Override
    public boolean verify(JCRUserNode user, String value) {
        if (user == null || value == null || value.isEmpty()) {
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
}
