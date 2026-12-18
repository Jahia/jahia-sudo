// Changes one key in the file of the configuration of the sudo module in karaf/etc, as an
// operator would with an editor, then waits until the module read the file.
String fileName = "org.jahia.community.sudo.cfg"
String key = "KEY_NAME"
String value = "KEY_VALUE"
long patienceMillis = 30000L

StringBuilder out = new StringBuilder()
try {
    def service = org.jahia.osgi.BundleUtils.getOsgiService("org.jahia.community.sudo.elevation.ElevationService", null)
    if (service == null) {
        throw new IllegalStateException("the sudo module does not run")
    }
    def before = service.getSettings()
    File file = new File(System.getProperty("karaf.etc"), fileName)
    List<String> lines = file.readLines("UTF-8")
    boolean found = false
    List<String> edited = lines.collect { line ->
        String trimmed = line.trim()
        if (!trimmed.startsWith("#") && trimmed.matches("^" + java.util.regex.Pattern.quote(key) + "\\s*[=:].*")) {
            found = true
            return key + " = " + value
        }
        return line
    }
    if (!found) {
        edited.add(key + " = " + value)
    }
    File temporary = new File(file.getParentFile(), "." + fileName + ".e2e")
    temporary.write(edited.join("\n") + "\n", "UTF-8")
    java.nio.file.Files.move(temporary.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING,
            java.nio.file.StandardCopyOption.ATOMIC_MOVE)

    long deadline = System.currentTimeMillis() + patienceMillis
    while (service.getSettings().is(before) && System.currentTimeMillis() < deadline) {
        Thread.sleep(100L)
    }
    out.append("EDITED=").append(!service.getSettings().is(before)).append("\n")
} catch (Throwable t) {
    out.append("SCRIPT_ERROR=").append(t.getClass().getName()).append(": ").append(t.getMessage()).append("\n")
}
setResult(out.toString())
