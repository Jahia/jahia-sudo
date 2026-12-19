// Reads, or writes back, the record of the elevation in the shared HTTP session of distributed-sessions.
// The action "read" gives the record. The action "write" puts the whole session back with this record, as a
// request that read the session before a drop would write it after the drop.
import org.jahia.osgi.BundleUtils

String sessionId = "SUDO_SESSION_KEY"
String action = "SUDO_RECORD_ACTION"
String record = "SUDO_RECORD_VALUE"
String attribute = "org.jahia.community.sudo.elevation"

StringBuilder out = new StringBuilder()
try {
    def manager = BundleUtils.getOsgiService("org.jahia.modules.session.HazelcastInstanceManager", null)
    def sessions = manager.getHazelcastInstance().getMap("spring:session:sessions")
    def session = sessions.get(sessionId)
    if (session == null) {
        throw new IllegalStateException("No shared session " + sessionId)
    }
    if (action == "write") {
        session.setAttribute(attribute, record)
        sessions.set(sessionId, session)
        session = sessions.get(sessionId)
    }
    out.append("FOUND=").append(session.getAttribute(attribute) ?: "none").append("\n")
} catch (Throwable t) {
    out.append("SCRIPT_ERROR=").append(t.getClass().getName()).append(": ").append(t.getMessage()).append("\n")
}
setResult(out.toString())
