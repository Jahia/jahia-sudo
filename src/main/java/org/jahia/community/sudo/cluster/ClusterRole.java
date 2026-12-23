package org.jahia.community.sudo.cluster;

import org.jahia.settings.SettingsBean;

/**
 * The place of this server in a cluster, as the settings of Jahia give it.
 */
public interface ClusterRole {

    /** @return the identifier of this node in the cluster; null when the cluster is off */
    String nodeId();

    /**
     * @return true on the processing node of a cluster, and on a server that is not in a cluster: a
     *         single server is its own processing node
     */
    boolean isProcessingServer();

    /** @return true when Jahia runs in a cluster, even with an identifier of the node that is not valid */
    default boolean isClusterOn() {
        return nodeId() != null;
    }

    /** @return the role that the settings of Jahia give, read at each call */
    static ClusterRole ofThisServer() {
        return new ClusterRole() {
            @Override
            public String nodeId() {
                SettingsBean settings = SettingsBean.getInstance();
                return settings == null || !settings.isClusterActivated() ? null
                        : System.getProperty("cluster.node.serverId");
            }

            @Override
            public boolean isClusterOn() {
                SettingsBean settings = SettingsBean.getInstance();
                return settings != null && settings.isClusterActivated();
            }

            @Override
            public boolean isProcessingServer() {
                SettingsBean settings = SettingsBean.getInstance();
                return settings == null || settings.isProcessingServer();
            }
        };
    }
}
