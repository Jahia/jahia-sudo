package org.jahia.community.sudo.admin;

/**
 * What the module needs from the mail service of Jahia. A separate interface, so that the tests
 * do not need the services of Jahia.
 */
public interface MailGateway {

    /** @return true if the mail settings of Jahia are active and valid */
    boolean isEnabled();

    /** @return the address of the administrator in the mail settings of Jahia; null or empty when none */
    String recipient();

    /** @return the sender address in the mail settings of Jahia; null or empty when none */
    String sender();

    /**
     * Sends a plain-text mail.
     *
     * @return true if the mail service accepted the mail
     */
    boolean send(String from, String to, String subject, String body);
}
