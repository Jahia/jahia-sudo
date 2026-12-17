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
     * <p>
     * A proof must show more than the session does. A proof that rests on something the user
     * enrolled (an authenticator, for example) is therefore only valid if that thing was enrolled
     * before {@code enrolledBefore}: whoever holds the session can enroll one of their own. A
     * proof that rests on nothing of that kind ignores the instant.
     *
     * @param user           the user that is signed in; the proof is always about this user, never
     *                       about the target
     * @param value          what the user typed
     * @param enrolledBefore epoch milliseconds; the elevation service computes it from the start
     *                       of the HTTP session and from the minimum age in the configuration
     * @return true only if the proof is valid
     */
    boolean verify(JCRUserNode user, String value, long enrolledBefore);
}
