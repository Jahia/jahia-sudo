package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.audit.AuditTrail;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.RejectedExecutionException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

public class ChangeNotifierTest {

    private static final ServerIdentity SERVER = new ServerIdentity("host", null);

    private MailGateway mail;
    private List<Runnable> queued;
    private ChangeNotifier notifier;
    private AuditTrail audit;

    @Before
    public void setUp() {
        mail = mock(MailGateway.class);
        when(mail.isEnabled()).thenReturn(true);
        when(mail.recipient()).thenReturn("admin@example.org");
        when(mail.sender()).thenReturn("jahia@example.org");
        when(mail.send(any(), any(), anyString(), anyString())).thenReturn(true);
        queued = new ArrayList<>();
        notifier = new ChangeNotifier(mail, SERVER, (task, delayMillis) -> queued.add(task));
        audit = AuditTrail.open();
    }

    @After
    public void tearDown() {
        audit.close();
    }

    private static ConfigChange change(Map<String, String> before, Map<String, String> after) {
        return ConfigChange.of(before, after, ConfigChange.Origin.FILE, null, 0L);
    }

    private void runQueued() {
        queued.forEach(Runnable::run);
        queued.clear();
    }

    @Test
    public void sendsOneMailForAChangeOfSeveralKeysOnAThreadOfItsOwn() {
        notifier.notify(change(Map.of(), Map.of("enabled", "false", "elevation.durationSeconds", "60")));

        verify(mail, never()).send(any(), any(), anyString(), anyString());
        assertEquals("the mail waits for its thread", 1, queued.size());
        runQueued();
        verify(mail, times(1)).send(eq("jahia@example.org"), eq("admin@example.org"), eq(ChangeMail.SUBJECT), anyString());
        assertTrue(audit.lines().toString(), audit.lines().contains(
                "INFO sudo: NOTIFICATION_SENT keys=[elevation.durationSeconds, enabled]"));
        assertEquals(NotificationStatus.READY, notifier.status());
    }

    @Test
    public void theChangesOfABurstShareOneMail() {
        notifier.notify(change(Map.of(), Map.of("enabled", "false")));
        notifier.notify(ConfigChange.of(Map.of("enabled", "false"), Map.of("enabled", "false", "elevation.maxAttempts", "5"),
                ConfigChange.Origin.PAGE, "alice", 0L));

        assertEquals("one mail waits for the burst", 1, queued.size());
        runQueued();
        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(mail, times(1)).send(any(), any(), eq(ChangeMail.SUBJECT), body.capture());
        assertTrue(body.getValue(), body.getValue().contains("Change 1 of 2:\n"));
        assertTrue(body.getValue(), body.getValue().contains("Origin: file, author unknown\n"));
        assertTrue(body.getValue(), body.getValue().contains("Origin: page of the administration, saved by alice\n"));
        assertTrue(body.getValue(), body.getValue().contains("- elevation.maxAttempts: (not set: the module uses its default, 3) -> 5\n"));
        assertEquals(List.of("INFO sudo: NOTIFICATION_SENT keys=[enabled, elevation.maxAttempts]"), audit.lines());

        notifier.notify(change(Map.of(), Map.of("enabled", "true")));
        assertEquals("a later change starts a new burst", 1, queued.size());
    }

    @Test
    public void aBurstThatEndsWithTheNotificationsOffSaysThatItsMailIsTheLast() {
        notifier.notify(change(Map.of(), Map.of("enabled", "false")));
        notifier.notify(change(Map.of("enabled", "false"), Map.of("enabled", "false", "notification.configChange", "false")));
        runQueued();

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(mail).send(any(), any(), anyString(), body.capture());
        assertTrue(body.getValue(), body.getValue().contains("this is the last mail about a change"));
    }

    @Test
    public void sendsNothingForAChangeThatTheModuleDoesNotRead() {
        notifier.notify(change(Map.of("e2e.update", "1"), Map.of("e2e.update", "2")));

        assertTrue(queued.isEmpty());
    }

    @Test
    public void turningTheNotificationsOffSendsOneLastMailThenNone() {
        notifier.notify(change(Map.of(), Map.of("notification.configChange", "false")));
        notifier.notify(change(Map.of("notification.configChange", "false"),
                Map.of("notification.configChange", "false", "enabled", "false")));
        runQueued();

        verify(mail, times(1)).send(any(), any(), anyString(), anyString());
    }

    @Test
    public void whenMailIsNotConfiguredItWritesAWarningAndSaysSo() {
        when(mail.isEnabled()).thenReturn(false);

        notifier.notify(change(Map.of(), Map.of("enabled", "false")));

        assertTrue(queued.isEmpty());
        assertEquals(List.of("WARN sudo: NOTIFICATION_NOT_SENT reason=MAIL_NOT_CONFIGURED keys=[enabled]"), audit.lines());
        assertEquals(NotificationStatus.MAIL_NOT_CONFIGURED, notifier.status());
    }

    @Test
    public void aMailThatDoesNotLeaveWritesAWarningUntilALaterOneLeaves() {
        when(mail.send(any(), any(), anyString(), anyString())).thenReturn(false);
        notifier.notify(change(Map.of(), Map.of("enabled", "false")));
        runQueued();

        assertEquals(List.of("WARN sudo: NOTIFICATION_NOT_SENT reason=SEND_FAILED keys=[enabled]"), audit.lines());
        assertEquals(NotificationStatus.LAST_SEND_FAILED, notifier.status());

        when(mail.send(any(), any(), anyString(), anyString())).thenReturn(true);
        notifier.notify(change(Map.of("enabled", "false"), Map.of("enabled", "true")));
        runQueued();
        assertEquals(NotificationStatus.READY, notifier.status());
    }

    @Test
    public void anErrorOfTheMailServiceIsAFailureAndNothingMore() {
        when(mail.send(any(), any(), anyString(), anyString())).thenThrow(new IllegalStateException("SMTP down"));
        notifier.notify(change(Map.of(), Map.of("enabled", "false")));

        runQueued();

        assertEquals(NotificationStatus.LAST_SEND_FAILED, notifier.status());
    }

    @Test
    public void aStoppedThreadIsAFailure() {
        MailScheduler stopped = (task, delayMillis) -> {
            throw new RejectedExecutionException("stopped");
        };
        ChangeNotifier withoutThread = new ChangeNotifier(mail, SERVER, stopped);

        withoutThread.notify(change(Map.of(), Map.of("enabled", "false")));

        assertEquals(List.of("WARN sudo: NOTIFICATION_NOT_SENT reason=STOPPED keys=[enabled]"), audit.lines());
        assertEquals(NotificationStatus.LAST_SEND_FAILED, withoutThread.status());
    }

    @Test
    public void noLineBreakReachesTheAddresses() {
        when(mail.recipient()).thenReturn("admin@example.org\r\nBcc: eve@example.org");
        when(mail.sender()).thenReturn("  ");
        notifier.notify(change(Map.of(), Map.of("enabled", "false")));

        runQueued();

        verify(mail).send(isNull(), eq("admin@example.org  Bcc: eve@example.org"), eq(ChangeMail.SUBJECT), anyString());
    }

    @Test
    public void aChangeMadeWhileTheNotificationsAreOffJoinsTheMailThatWaits() {
        Map<String, String> on = Map.of("enabled", "true");
        Map<String, String> off = Map.of("enabled", "true", "notification.configChange", "false");
        Map<String, String> offWithRule = Map.of("enabled", "true", "notification.configChange", "false",
                "rule.zzz.users", "mallory");
        Map<String, String> onWithRule = Map.of("enabled", "true", "notification.configChange", "true",
                "rule.zzz.users", "mallory");

        notifier.notify(change(on, off));
        notifier.notify(change(off, offWithRule));
        notifier.notify(change(offWithRule, onWithRule));
        runQueued();

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(mail, times(1)).send(any(), any(), anyString(), body.capture());
        assertTrue(body.getValue(), body.getValue().contains("Change 2 of 3:\n"));
        assertTrue(body.getValue(), body.getValue().contains("- rule.zzz.users: (not set: the module uses its default, no user) -> mallory\n"));
    }

    @Test
    public void theLastMailListsEveryChangeOfItsBurst() {
        Map<String, String> off = Map.of("notification.configChange", "false");
        Map<String, String> offWithRule = Map.of("notification.configChange", "false", "rule.zzz.users", "mallory");

        notifier.notify(change(Map.of(), off));
        notifier.notify(change(off, offWithRule));
        runQueued();

        ArgumentCaptor<String> body = ArgumentCaptor.forClass(String.class);
        verify(mail, times(1)).send(any(), any(), anyString(), body.capture());
        assertTrue(body.getValue(), body.getValue().contains("- rule.zzz.users: (not set: the module uses its default, no user) -> mallory\n"));
        assertTrue(body.getValue(), body.getValue().contains("this is the last mail about a change"));
    }

    @Test
    public void aChangeWhileTheNotificationsAreOffAndNoMailWaitsSendsNothing() {
        notifier.notify(change(Map.of("notification.configChange", "false"),
                Map.of("notification.configChange", "false", "enabled", "false")));

        assertTrue(queued.isEmpty());
        assertTrue(audit.lines().isEmpty());
    }

    @Test
    public void theAuditOfAMailSaysHowManyKeysItLeavesOut() {
        Map<String, String> after = new java.util.TreeMap<>();
        for (int i = 0; i < 40; i++) {
            after.put("rule.some-long-rule-identifier-" + i + ".users", "bob");
        }
        notifier.notify(change(Map.of(), after));
        runQueued();

        String line = audit.lines().get(0);
        assertTrue(line, line.startsWith("INFO sudo: NOTIFICATION_SENT keys=[rule.some-long-rule-identifier-0.users, "));
        assertTrue(line, line.matches(".*\\(\\+\\d+ more\\)]$"));
    }
}
