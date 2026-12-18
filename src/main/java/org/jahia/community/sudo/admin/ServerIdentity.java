package org.jahia.community.sudo.admin;

import org.jahia.settings.SettingsBean;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.InetAddress;
import java.net.UnknownHostException;

/**
 * Names the server in a mail: its host name, and its node in a cluster. Immutable.
 */
public final class ServerIdentity {

    private static final Logger LOGGER = LoggerFactory.getLogger(ServerIdentity.class);
    private static final String CLUSTER_NODE_PROPERTY = "cluster.node.serverId";
    private static final String UNKNOWN_HOST = "unknown host";

    private final String hostName;
    private final String clusterNodeId;

    public ServerIdentity(String hostName, String clusterNodeId) {
        this.hostName = hostName;
        this.clusterNodeId = clusterNodeId;
    }

    /** @return the identity of this server: its host name, and its cluster node when the cluster is on */
    static ServerIdentity ofThisServer() {
        return new ServerIdentity(hostName(), clusterNodeId());
    }

    private static String hostName() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (UnknownHostException e) {
            LOGGER.debug("The host name of this server is unknown", e);
            return UNKNOWN_HOST;
        }
    }

    private static String clusterNodeId() {
        SettingsBean settings = SettingsBean.getInstance();
        if (settings == null || !settings.isClusterActivated()) {
            return null;
        }
        return System.getProperty(CLUSTER_NODE_PROPERTY);
    }

    public String getHostName() {
        return hostName;
    }

    /** @return the identifier of this node in the cluster; null when the cluster is off */
    public String getClusterNodeId() {
        return clusterNodeId;
    }
}
