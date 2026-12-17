package org.jahia.community.sudo.proof;

import org.jahia.services.content.decorator.JCRUserNode;

/**
 * Checks one type of proof that a user is who the session says. An implementation is an OSGi
 * service; the elevation service picks the one whose type a rule accepts.
 */
public interface ProofVerifier {

    /**
     * @return the type of proof, as written in the {@code proofs} of a rule; lower case
     */
    String getType();

    /**
     * Checks a proof. Must return false, and not throw, when the proof cannot be checked.
     *
     * @param user  the user that is signed in; the proof is always about this user, never about the target
     * @param value what the user typed
     * @return true only if the proof is valid
     */
    boolean verify(JCRUserNode user, String value);
}
