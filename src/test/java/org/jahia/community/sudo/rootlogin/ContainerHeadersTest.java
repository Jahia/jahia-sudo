package org.jahia.community.sudo.rootlogin;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import javax.management.Attribute;
import javax.management.AttributeList;
import javax.management.AttributeNotFoundException;
import javax.management.DynamicMBean;
import javax.management.MBeanInfo;
import javax.management.MBeanServer;
import javax.management.MBeanServerFactory;
import javax.management.ObjectName;

import org.junit.Before;
import org.junit.Test;

public class ContainerHeadersTest {

    private static final String VALVE_OF_THE_HOST = "Catalina:type=Valve,host=localhost,name=RemoteIpValve";
    private static final String VALVE_OF_THE_CONTEXT = "Catalina:type=Valve,host=localhost,context=/,name=RemoteIpValve";
    private static final String ANOTHER_VALVE = "Catalina:type=Valve,host=localhost,name=AccessLogValve";

    private MBeanServer server;

    @Before
    public void setUp() {
        // A server of its own for each test. The factory keeps no reference to it.
        server = MBeanServerFactory.newMBeanServer();
    }

    /** Tomcat gives its valves as JMX beans, and the attribute keeps the case of the XML attribute. */
    private void valve(String name, Object remoteIpHeader) throws Exception {
        server.registerMBean(new FakeValve(remoteIpHeader), new ObjectName(name));
    }

    private static Set<String> setOf(String... names) {
        return new HashSet<>(Arrays.asList(names));
    }

    @Test
    public void readsTheHeaderOfTheValveThatReplacesTheAddressOfThePeer() throws Exception {
        valve(VALVE_OF_THE_HOST, "x-forwarded-for");

        assertEquals(setOf("x-forwarded-for"), ContainerHeaders.read(server));
    }

    @Test
    public void givesTheNameInLowerCaseBecauseAHeaderNameHasNoCase() throws Exception {
        valve(VALVE_OF_THE_HOST, " X-Real-IP ");

        assertEquals(setOf("x-real-ip"), ContainerHeaders.read(server));
    }

    @Test
    public void readsEveryValveOfThisKind() throws Exception {
        valve(VALVE_OF_THE_HOST, "X-Forwarded-For");
        valve(VALVE_OF_THE_CONTEXT, "X-Real-IP");

        assertEquals(setOf("x-forwarded-for", "x-real-ip"), ContainerHeaders.read(server));
    }

    @Test
    public void ignoresTheOtherValves() throws Exception {
        valve(ANOTHER_VALVE, "X-Real-IP");

        assertTrue(ContainerHeaders.read(server).isEmpty());
    }

    @Test
    public void knowsNoHeaderWhenTheContainerHasNoSuchValve() {
        assertTrue(ContainerHeaders.read(server).isEmpty());
    }

    @Test
    public void ignoresAValueThatIsNotAName() throws Exception {
        valve(VALVE_OF_THE_HOST, "  ");
        valve(VALVE_OF_THE_CONTEXT, 42);

        assertTrue(ContainerHeaders.read(server).isEmpty());
    }

    @Test
    public void keepsTheAnswersThatItGotWhenOneValveDoesNotAnswer() throws Exception {
        valve(VALVE_OF_THE_HOST, new AttributeNotFoundException("no such attribute"));
        valve(VALVE_OF_THE_CONTEXT, "X-Real-IP");

        assertEquals(setOf("x-real-ip"), ContainerHeaders.read(server));
    }

    @Test
    public void knowsNoHeaderWhenTheContainerCannotBeAsked() {
        MBeanServer closed = mock(MBeanServer.class);
        when(closed.queryNames(any(), any())).thenThrow(new SecurityException("not allowed"));

        assertEquals(Collections.emptySet(), ContainerHeaders.read(closed));
    }

    @Test
    public void asksTheContainerOfThisJavaProcess() {
        // No Tomcat runs in a unit test: the answer is empty, and the call must not fail.
        assertTrue(ContainerHeaders.read().isEmpty());
    }

    /** Answers one attribute, with a value or with an error. */
    private static final class FakeValve implements DynamicMBean {

        private final Object remoteIpHeader;

        private FakeValve(Object remoteIpHeader) {
            this.remoteIpHeader = remoteIpHeader;
        }

        @Override
        public Object getAttribute(String attribute) throws AttributeNotFoundException {
            if (!"remoteIpHeader".equals(attribute)) {
                throw new AttributeNotFoundException(attribute);
            }
            if (remoteIpHeader instanceof AttributeNotFoundException) {
                throw (AttributeNotFoundException) remoteIpHeader;
            }
            return remoteIpHeader;
        }

        @Override
        public void setAttribute(Attribute attribute) {
            // The module only reads.
        }

        @Override
        public AttributeList getAttributes(String[] attributes) {
            return new AttributeList();
        }

        @Override
        public AttributeList setAttributes(AttributeList attributes) {
            return new AttributeList();
        }

        @Override
        public Object invoke(String actionName, Object[] params, String[] signature) {
            return null;
        }

        @Override
        public MBeanInfo getMBeanInfo() {
            return new MBeanInfo(FakeValve.class.getName(), "A valve for a test", null, null, null, null);
        }
    }
}
