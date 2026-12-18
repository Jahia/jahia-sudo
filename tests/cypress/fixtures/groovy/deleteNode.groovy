// Removes a node that a test created, if it is there.
import org.jahia.services.content.JCRSessionWrapper
import org.jahia.services.content.JCRTemplate

String path = "NODE_PATH"

StringBuilder out = new StringBuilder()
try {
    JCRTemplate.getInstance().doExecuteWithSystemSessionAsUser(null, "default", null, { JCRSessionWrapper session ->
        if (session.nodeExists(path)) {
            session.getNode(path).remove()
            session.save()
            out.append("REMOVED=true\n")
        } else {
            out.append("REMOVED=false\n")
        }
        return null
    })
} catch (Throwable t) {
    out.append("SCRIPT_ERROR=").append(t.getClass().getName()).append(": ").append(t.getMessage()).append("\n")
}
setResult(out.toString())
