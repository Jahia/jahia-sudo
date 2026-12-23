// Adds a global user to a global group, or removes it. ACTION is add or remove.
import org.jahia.services.content.JCRCallback
import org.jahia.services.content.JCRSessionWrapper
import org.jahia.services.content.JCRTemplate
import org.jahia.services.usermanager.JahiaGroupManagerService
import org.jahia.services.usermanager.JahiaUserManagerService

String action = "MEMBER_ACTION"
String userName = "MEMBER_USER"
String groupName = "MEMBER_GROUP"

StringBuilder out = new StringBuilder()
try {
    JCRTemplate.getInstance().doExecuteWithSystemSession({ JCRSessionWrapper session ->
        def user = JahiaUserManagerService.getInstance().lookupUser(userName, session)
        def group = JahiaGroupManagerService.getInstance().lookupGroup(null, groupName, session)
        if (group == null) {
            throw new IllegalStateException("no group named " + groupName)
        }
        if (action == "add") {
            if (user == null) {
                throw new IllegalStateException("no user named " + userName)
            }
            group.addMember(user)
        } else if (user != null) {
            group.removeMember(user)
        }
        session.save()
        out.append("MEMBER=").append(user != null && group.isMember(user)).append("\n")
        return null
    } as JCRCallback)
    out.append("DONE=").append(action).append("\n")
} catch (Throwable t) {
    out.append("SCRIPT_ERROR=").append(t.getClass().getName()).append(": ").append(t.getMessage()).append("\n")
}
setResult(out.toString())
