// Tells whether this node gives a user a permission on the root node, in a JCR session of that user: the
// check that the module makes for the settings page (JcrAccessCheck: hasPermission on "/"). It writes
// nothing. It never looks the user up through the user manager: a lookup that the JCR of this node cannot
// answer yet caches "no such user" for 600 seconds, and Jahia copies that entry to every node. It reads the
// user node in the JCR instead, and a new session at each call reads the roles and the grants again.
import org.jahia.services.content.JCRCallback
import org.jahia.services.content.JCRContentUtils
import org.jahia.services.content.JCRSessionWrapper
import org.jahia.services.content.JCRTemplate
import org.jahia.services.content.decorator.JCRUserNode

import javax.jcr.query.Query

String userName = "USER_NAME"
String permission = "PERMISSION_NAME"

StringBuilder out = new StringBuilder()
try {
    def user = JCRTemplate.getInstance().doExecuteWithSystemSession({ JCRSessionWrapper session ->
        def query = session.getWorkspace().getQueryManager().createQuery(
                "SELECT * FROM [jnt:user] WHERE localname()='" + JCRContentUtils.sqlEncode(userName)
                        + "' AND ISDESCENDANTNODE('/users/')", Query.JCR_SQL2)
        query.setLimit(1)
        def nodes = query.execute().getNodes()
        return nodes.hasNext() ? ((JCRUserNode) nodes.nextNode()).getJahiaUser() : null
    } as JCRCallback)
    if (user == null) {
        out.append("PERMISSION=false\nUSER=none\n")
    } else {
        boolean granted = JCRTemplate.getInstance().doExecute(user, "default", null, { JCRSessionWrapper session ->
            return session.getNode("/").hasPermission(permission)
        } as JCRCallback)
        out.append("PERMISSION=").append(granted).append("\nUSER=found\n")
    }
} catch (Throwable t) {
    out.append("SCRIPT_ERROR=").append(t.getClass().getName()).append(": ").append(t.getMessage()).append("\n")
}
setResult(out.toString())
