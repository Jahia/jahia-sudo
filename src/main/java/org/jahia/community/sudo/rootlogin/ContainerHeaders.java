package org.jahia.community.sudo.rootlogin;

import java.lang.management.ManagementFactory;
import java.util.Collections;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;

import javax.management.JMException;
import javax.management.MBeanServer;
import javax.management.ObjectName;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Asks the servlet container in which headers it reads the address of a client.
 * <p>
 * The RemoteIpValve of Tomcat replaces the address of the peer with an address of a header, and
 * leaves in this header only the part that it did not trust. The module must not read an address
 * in such a header. The header is {@code X-Forwarded-For} unless the attribute
 * {@code remoteIpHeader} of the valve names another one. Tomcat gives each valve as a JMX bean, so
 * the module can read this attribute with no dependency on Tomcat.
 * <p>
 * An answer that cannot be read is an empty answer. It never fails the caller.
 */
final class ContainerHeaders {

    private static final Logger LOGGER = LoggerFactory.getLogger(ContainerHeaders.class);

    /** Each RemoteIpValve, whether it belongs to the engine, to a host or to a web application. */
    private static final String VALVES = "*:type=Valve,name=RemoteIpValve,*";
    private static final String ATTRIBUTE = "remoteIpHeader";

    private ContainerHeaders() {
    }

    /**
     * @return the names, in lower case, of the headers in which the container of this Java process
     *         reads the address of a client. The set is empty when the container has no such valve,
     *         or when it does not answer.
     */
    static Set<String> read() {
        try {
            return read(ManagementFactory.getPlatformMBeanServer());
        } catch (RuntimeException e) {
            LOGGER.warn("Cannot ask the servlet container which header holds the address of a client: {}",
                    e.toString());
            return Collections.emptySet();
        }
    }

    static Set<String> read(MBeanServer server) {
        Set<String> headers = new TreeSet<>();
        try {
            for (ObjectName valve : server.queryNames(new ObjectName(VALVES), null)) {
                addHeaderOf(valve, server, headers);
            }
        } catch (JMException | RuntimeException e) {
            LOGGER.warn("Cannot list the valves of the servlet container: {}", e.toString());
        }
        return Collections.unmodifiableSet(headers);
    }

    private static void addHeaderOf(ObjectName valve, MBeanServer server, Set<String> headers) {
        try {
            Object header = server.getAttribute(valve, ATTRIBUTE);
            if (header instanceof String && !((String) header).trim().isEmpty()) {
                headers.add(((String) header).trim().toLowerCase(Locale.ROOT));
            }
        } catch (JMException | RuntimeException e) {
            LOGGER.warn("Cannot read the attribute {} of the valve {}: {}", ATTRIBUTE, valve, e.toString());
        }
    }
}
