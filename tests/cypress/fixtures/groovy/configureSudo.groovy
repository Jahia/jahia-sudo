// Replaces the whole configuration of the sudo module, then waits until the module read it.
// The classes of the module are not visible from a provisioning script, so the script finds
// the service by its name and calls it without its type.
import groovy.json.JsonSlurper
import org.jahia.osgi.BundleUtils
import org.osgi.service.cm.ConfigurationAdmin

String pid = "org.jahia.community.sudo"
String fileKey = "felix.fileinstall.filename"
long patienceMillis = 15000L

StringBuilder out = new StringBuilder()
try {
    Map wanted = new JsonSlurper().parseText('PROPERTIES_JSON') as Map
    def service = BundleUtils.getOsgiService("org.jahia.community.sudo.elevation.ElevationService", null)
    if (service == null) {
        throw new IllegalStateException("the sudo module does not run")
    }
    def before = service.getSettings()

    def configuration = BundleUtils.getOsgiService(ConfigurationAdmin.class, null).getConfiguration(pid, null)
    Hashtable<String, Object> properties = new Hashtable<>()
    def current = configuration.getProperties()
    if (current != null && current.get(fileKey) != null) {
        // The configuration stays the one of its file in karaf/etc.
        properties.put(fileKey, current.get(fileKey))
    }
    wanted.each { key, value -> properties.put(key.toString(), value.toString()) }
    // The module ignores this key. It makes each update differ from the one before.
    properties.put("e2e.update", String.valueOf(System.nanoTime()))
    configuration.update(properties)

    long deadline = System.currentTimeMillis() + patienceMillis
    while (service.getSettings().is(before) && System.currentTimeMillis() < deadline) {
        Thread.sleep(100L)
    }
    if (service.getSettings().is(before)) {
        throw new IllegalStateException("the sudo module did not read its new configuration")
    }
    def settings = service.getSettings()
    out.append("CONFIGURED=true\n")
    out.append("ENABLED=").append(settings.isEnabled()).append("\n")
    out.append("RULES=").append(settings.getRules().size()).append("\n")
    out.append("ROOT_DENIED=").append(settings.getRootLogin().isDenied()).append("\n")
    out.append("WARNINGS=").append(settings.getWarnings().size()).append("\n")
    settings.getWarnings().each { warning -> out.append("WARNING: ").append(warning).append("\n") }
} catch (Throwable t) {
    out.append("SCRIPT_ERROR=").append(t.getClass().getName()).append(": ").append(t.getMessage()).append("\n")
}
setResult(out.toString())
