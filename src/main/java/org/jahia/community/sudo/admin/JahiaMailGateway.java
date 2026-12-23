package org.jahia.community.sudo.admin;

import org.jahia.services.mail.MailService;

/**
 * The mail service of Jahia, with the settings of the server administration.
 * <p>
 * Up to Jahia 8.2.3 the service reads the mail settings of the server. From Jahia 8.2.4 it hands
 * the mail to the mail-service module: the default recipient and the default sender are then null,
 * and the module applies the addresses of its own configuration.
 */
final class JahiaMailGateway implements MailGateway {

    private static MailService service() {
        return MailService.getInstance();
    }

    @Override
    public boolean isEnabled() {
        MailService service = service();
        return service != null && service.isEnabled();
    }

    @Override
    public String recipient() {
        MailService service = service();
        return service == null ? null : service.defaultRecipient();
    }

    @Override
    public String sender() {
        MailService service = service();
        return service == null ? null : service.defaultSender();
    }

    @Override
    public boolean send(String from, String to, String subject, String body) {
        MailService service = service();
        return service != null && service.sendMessage(from, to, null, null, subject, body);
    }
}
