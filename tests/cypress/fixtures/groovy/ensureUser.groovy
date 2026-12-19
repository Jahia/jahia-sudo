// Creates a user if it does not exist yet, with the password that the specs give. The phases of
// the cluster specs share their users, so a phase never deletes a user that another one uses.
// It asks the JCR whether the user exists, not the user manager: a lookup of a missing user caches
// "no such user" for 600 seconds, and the cache of Jahia copies that entry to the other nodes.
import org.jahia.services.content.JCRCallback
import org.jahia.services.content.JCRContentUtils
import org.jahia.services.content.JCRSessionWrapper
import org.jahia.services.content.JCRTemplate
import org.jahia.services.usermanager.JahiaUserManagerService

import javax.jcr.query.Query

String userName = "USER_NAME"
String userSecret = "USER_SECRET"

StringBuilder out = new StringBuilder()
try {
    JahiaUserManagerService users = JahiaUserManagerService.getInstance()
    boolean created = JCRTemplate.getInstance().doExecuteWithSystemSession({ JCRSessionWrapper session ->
        def query = session.getWorkspace().getQueryManager().createQuery(
                "SELECT [j:nodename] FROM [jnt:user] WHERE localname()='" + JCRContentUtils.sqlEncode(userName)
                        + "' AND ISDESCENDANTNODE('/users/')", Query.JCR_SQL2)
        query.setLimit(1)
        if (query.execute().getRows().hasNext()) {
            return false
        }
        users.createUser(userName, userSecret, new Properties(), session)
        session.save()
        return true
    } as JCRCallback)
    out.append("CREATED=").append(created).append("\n")
    out.append("EXISTS=").append(users.lookupUser(userName) != null).append("\n")
} catch (Throwable t) {
    out.append("SCRIPT_ERROR=").append(t.getClass().getName()).append(": ").append(t.getMessage()).append("\n")
}
setResult(out.toString())
