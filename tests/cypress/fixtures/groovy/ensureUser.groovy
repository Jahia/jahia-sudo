// Creates a user if it does not exist yet, with the password that the specs give. The phases of
// the cluster specs share their users, so a phase never deletes a user that another one uses.
import org.jahia.services.content.JCRCallback
import org.jahia.services.content.JCRSessionWrapper
import org.jahia.services.content.JCRTemplate
import org.jahia.services.usermanager.JahiaUserManagerService

String userName = "USER_NAME"
String userSecret = "USER_SECRET"

StringBuilder out = new StringBuilder()
try {
    JahiaUserManagerService users = JahiaUserManagerService.getInstance()
    if (users.lookupUser(userName) != null) {
        out.append("CREATED=false\n")
    } else {
        JCRTemplate.getInstance().doExecuteWithSystemSession({ JCRSessionWrapper session ->
            users.createUser(userName, userSecret, new Properties(), session)
            session.save()
            return null
        } as JCRCallback)
        out.append("CREATED=true\n")
    }
    out.append("EXISTS=").append(users.lookupUser(userName) != null).append("\n")
} catch (Throwable t) {
    out.append("SCRIPT_ERROR=").append(t.getClass().getName()).append(": ").append(t.getMessage()).append("\n")
}
setResult(out.toString())
