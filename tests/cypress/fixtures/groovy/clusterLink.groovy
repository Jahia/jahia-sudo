// For the cluster specs only: cuts or restores the link of the sudo module to the topic of the
// cluster on this node, as when the clustering bundle goes away or when a message is lost. It
// calls the component of the module the way OSGi would; the module ships no hook for it.
//   cut       the topic service goes away: the module fails closed
//   link      the topic service comes back
//   detach    the module stops hearing the other nodes, but does not know it: a message is lost
//   reattach  the module hears the other nodes again, with a listener of this script
//   reset     removes the listener of this script, then links the module again the way OSGi does
//   heal      links the module again if it is cut, so that a failed spec leaves a working node
import org.jahia.osgi.BundleUtils

String action = "LINK_ACTION"
String manualListener = "LISTENER_ID"
String topicName = "org.jahia.community.sudo"

StringBuilder out = new StringBuilder()
try {
    def cluster = BundleUtils.getOsgiService("org.jahia.community.sudo.cluster.SudoCluster", null)
    def topic = BundleUtils.getOsgiService("org.jahia.services.hazelcast.HazelcastTopic", null)
    if (cluster == null || topic == null) {
        throw new IllegalStateException("the sudo module or the topic service does not run")
    }
    switch (action) {
        case "cut":
            cluster.unbindTopic(topic)
            break
        case "link":
            cluster.bindTopic(topic)
            break
        case "detach":
            def connection = cluster.@connection.get()
            topic.removeListener(topicName, connection.@listenerId)
            break
        case "reattach":
            Class listenerType = topic.getClass().getClassLoader()
                    .loadClass('org.jahia.services.hazelcast.HazelcastTopic$MessageListener')
            def listener = { message -> cluster.receive(message) }.asType(listenerType)
            out.append("LISTENER=").append(topic.addListener(topicName, listener)).append("\n")
            break
        case "reset":
            topic.removeListener(topicName, manualListener)
            cluster.unbindTopic(topic)
            cluster.bindTopic(topic)
            break
        case "heal":
            if (cluster.state().name() == "UNAVAILABLE") {
                cluster.bindTopic(topic)
            }
            break
        default:
            throw new IllegalArgumentException("unknown action " + action)
    }
    out.append("STATE=").append(cluster.state()).append("\n")
} catch (Throwable t) {
    out.append("SCRIPT_ERROR=").append(t.getClass().getName()).append(": ").append(t.getMessage()).append("\n")
}
setResult(out.toString())
