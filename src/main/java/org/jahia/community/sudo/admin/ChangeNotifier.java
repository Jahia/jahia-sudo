package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.audit.SudoAudit;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Sends the mail about a change of the configuration to the administrator of the server.
 * <p>
 * The mail leaves on a thread of its own, a short time after the first change: a mail server that
 * is slow or down never holds a save nor a request, and the changes of a burst share one mail. A
 * mail that cannot leave writes an audit warning, and the status says so until a later mail
 * leaves. Thread-safe.
 */
final class ChangeNotifier {

    /** How long the first change of a burst waits for the others before its mail leaves. */
    static final long BURST_MILLIS = 3000L;

    private static final Logger LOGGER = LoggerFactory.getLogger(ChangeNotifier.class);

    private final MailGateway mail;
    private final ServerIdentity server;
    private final MailScheduler scheduler;
    private final AtomicBoolean lastSendFailed = new AtomicBoolean();
    private final Object lock = new Object();
    private List<ConfigChange> pending = new ArrayList<>();

    ChangeNotifier(MailGateway mail, ServerIdentity server, MailScheduler scheduler) {
        this.mail = mail;
        this.server = server;
        this.scheduler = scheduler;
    }

    /**
     * Sends a mail for the change, if the notifications were on before it or are on after it. Once
     * a mail waits, every later change joins it until it leaves, also a change made while the
     * notifications are off: a burst cannot hide a change between "off" and "on".
     */
    void notify(ConfigChange change) {
        if (change.isEmpty()) {
            return;
        }
        boolean first;
        synchronized (lock) {
            if (!change.isToNotify() && pending.isEmpty()) {
                return;
            }
            if (!isMailEnabled()) {
                SudoAudit.warn("sudo: NOTIFICATION_NOT_SENT reason=MAIL_NOT_CONFIGURED keys={}",
                        SudoAudit.list(change.getKeys()));
                return;
            }
            first = pending.isEmpty();
            pending.add(change);
        }
        if (!first) {
            return;
        }
        try {
            scheduler.schedule(this::sendPending, BURST_MILLIS);
        } catch (RejectedExecutionException e) {
            LOGGER.debug("The mail about the change was refused by its executor", e);
            failed(takePending(), "STOPPED");
        }
    }

    private List<ConfigChange> takePending() {
        synchronized (lock) {
            List<ConfigChange> taken = pending;
            pending = new ArrayList<>();
            return taken;
        }
    }

    private void sendPending() {
        List<ConfigChange> changes = takePending();
        if (changes.isEmpty()) {
            return;
        }
        boolean sent;
        try {
            sent = mail.send(blankToNull(mail.sender()), blankToNull(mail.recipient()), ChangeMail.SUBJECT,
                    ChangeMail.body(changes, server));
        } catch (RuntimeException | LinkageError e) {
            // A LinkageError when the module stops while a mail waits: the mail is lost, and the audit says so.
            LOGGER.debug("The mail about the change could not be sent", e);
            sent = false;
        }
        if (sent) {
            lastSendFailed.set(false);
            SudoAudit.info("sudo: NOTIFICATION_SENT keys={}", SudoAudit.list(keys(changes)));
        } else {
            failed(changes, "SEND_FAILED");
        }
    }

    private void failed(List<ConfigChange> changes, String reason) {
        lastSendFailed.set(true);
        SudoAudit.warn("sudo: NOTIFICATION_NOT_SENT reason={} keys={}", reason, SudoAudit.list(keys(changes)));
    }

    private static Set<String> keys(List<ConfigChange> changes) {
        Set<String> keys = new LinkedHashSet<>();
        changes.forEach(change -> keys.addAll(change.getKeys()));
        return keys;
    }

    /** @return whether a mail can be sent now, as far as the module knows */
    NotificationStatus status() {
        if (!isMailEnabled()) {
            return NotificationStatus.MAIL_NOT_CONFIGURED;
        }
        return lastSendFailed.get() ? NotificationStatus.LAST_SEND_FAILED : NotificationStatus.READY;
    }

    private boolean isMailEnabled() {
        try {
            return mail.isEnabled();
        } catch (RuntimeException e) {
            LOGGER.debug("The mail service could not tell whether it is enabled", e);
            return false;
        }
    }

    /** The sender and the recipient are header values: no line break may reach them. */
    private static String blankToNull(String address) {
        if (address == null) {
            return null;
        }
        String stripped = ChangeMail.strip(address).trim();
        return stripped.isEmpty() ? null : stripped;
    }
}
