// Tells whether this node finds a user in its own JCR, and what the user path cache of Jahia holds for
// the user. It never looks the user up through that cache: a lookup that the JCR of this node cannot
// answer yet caches "no such user" for 600 seconds, and Jahia copies that entry to every node.
import net.sf.ehcache.CacheManager
import org.jahia.services.content.JCRCallback
import org.jahia.services.content.JCRContentUtils
import org.jahia.services.content.JCRSessionWrapper
import org.jahia.services.content.JCRTemplate

import javax.jcr.query.Query

String userName = "USER_NAME"
String cacheName = "org.jahia.services.usermanager.JahiaUserManagerService.userPathByUserNameCache"

StringBuilder out = new StringBuilder()
try {
    String path = JCRTemplate.getInstance().doExecuteWithSystemSession({ JCRSessionWrapper session ->
        def query = session.getWorkspace().getQueryManager().createQuery(
                "SELECT [j:nodename] FROM [jnt:user] WHERE localname()='" + JCRContentUtils.sqlEncode(userName)
                        + "' AND ISDESCENDANTNODE('/users/')", Query.JCR_SQL2)
        query.setLimit(1)
        def rows = query.execute().getRows()
        return rows.hasNext() ? rows.nextRow().getPath() : ""
    } as JCRCallback)
    out.append("JCR=").append(path.isEmpty() ? "none" : path).append("\n")

    // getQuiet reads an entry without creating it, unlike the lookup of the user manager.
    String cached = "absent"
    def cache = CacheManager.getCacheManager("org.jahia.ehcachemanager")?.getEhcache(cacheName)
    if (cache == null) {
        throw new IllegalStateException("No cache " + cacheName)
    }
    cache.getKeys().each { key ->
        if (key.user == userName && key.site == null) {
            def element = cache.getQuiet(key)
            if (element != null) {
                cached = element.getObjectValue() == "" ? "missing" : "found"
            }
        }
    }
    out.append("CACHE=").append(cached).append("\n")
} catch (Throwable t) {
    out.append("SCRIPT_ERROR=").append(t.getClass().getName()).append(": ").append(t.getMessage()).append("\n")
}
setResult(out.toString())
