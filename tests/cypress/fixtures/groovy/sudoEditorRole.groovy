// Creates, or removes, a server role that holds the named permissions. ACTION is create or
// remove. A permission is found by its name: in /permissions for one of Jahia, and in
// /modules/<module>/<version>/permissions for one that a module declares.
import org.jahia.services.content.JCRCallback
import org.jahia.services.content.JCRSessionWrapper
import org.jahia.services.content.JCRTemplate

import javax.jcr.Value
import javax.jcr.query.Query

String action = "ROLE_ACTION"
String roleName = "ROLE_NAME"
List<String> permissionNames = "ROLE_PERMISSIONS".split(",").collect { it.trim() }.findAll { !it.isEmpty() }

StringBuilder out = new StringBuilder()
try {
    JCRTemplate.getInstance().doExecuteWithSystemSession({ JCRSessionWrapper session ->
        def roles = session.getNode("/roles")
        if (roles.hasNode(roleName)) {
            roles.getNode(roleName).remove()
        }
        if (action == "create") {
            def role = roles.addNode(roleName, "jnt:role")
            role.setProperty("j:roleGroup", "server-role")
            role.setProperty("j:privilegedAccess", true)
            List<Value> permissions = permissionNames.collect { name ->
                def query = session.getWorkspace().getQueryManager().createQuery(
                        "SELECT * FROM [jnt:permission] WHERE localname() = '" + name + "'",
                        Query.JCR_SQL2)
                def nodes = query.execute().getNodes()
                if (!nodes.hasNext()) {
                    throw new IllegalStateException("no permission named " + name)
                }
                def permission = nodes.nextNode()
                out.append("PERMISSION ").append(permission.getPath()).append("\n")
                return session.getValueFactory().createValue(permission, true)
            }
            role.setProperty("j:permissionNames", permissionNames as String[])
            role.setProperty("j:permissions", permissions as Value[])
        }
        session.save()
        return null
    } as JCRCallback)
    out.append("DONE=").append(action).append("\n")
} catch (Throwable t) {
    out.append("SCRIPT_ERROR=").append(t.getClass().getName()).append(": ").append(t.getMessage()).append("\n")
}
setResult(out.toString())
