// Lists the open WebSocket sessions of the server and the Jahia user that each one holds.
// The GraphQL endpoint of Jahia copies the current user into the session when the socket opens,
// and keeps it for the life of the socket: this script reads that copy.
// A socket tells itself apart by the query string of its URL, which the spec chooses.
// The sessions are not reachable through a public API, so the script reads the field of Tomcat
// that holds them. A change of that field makes the script fail, never answer "no socket".
import java.lang.reflect.Field
import javax.websocket.Session
import org.jahia.settings.SettingsBean

String userProperty = "org.jahia.usermanager.jahiauser"
String containerAttribute = "javax.websocket.server.ServerContainer"
String sessionsField = "endpointSessionMap"

StringBuilder out = new StringBuilder()
try {
    def container = SettingsBean.getInstance().getServletContext().getAttribute(containerAttribute)
    if (container == null) {
        throw new IllegalStateException("the server has no WebSocket container")
    }
    Field field = null
    for (Class c = container.getClass(); c != null && field == null; c = c.getSuperclass()) {
        field = c.getDeclaredFields().find { it.getName() == sessionsField }
    }
    if (field == null) {
        throw new IllegalStateException("the WebSocket container has no field " + sessionsField)
    }
    field.setAccessible(true)
    Map sessionsByEndpoint = field.get(container) as Map
    int count = 0
    sessionsByEndpoint.values().each { sessions ->
        sessions.each { s ->
            Session session = s as Session
            def user = session.getUserProperties().get(userProperty)
            out.append("SOCKET query=").append(session.getQueryString()).append(" user=")
                    .append(user == null ? "none" : user.getUsername()).append("\n")
            count++
        }
    }
    out.append("SOCKETS=").append(count).append("\n")
} catch (Throwable t) {
    out.append("SCRIPT_ERROR=").append(t.getClass().getName()).append(": ").append(t.getMessage()).append("\n")
}
setResult(out.toString())
