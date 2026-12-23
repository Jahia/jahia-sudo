// Reads the file of the configuration of the sudo module in karaf/etc, as an operator would.
String fileName = "org.jahia.community.sudo.cfg"
StringBuilder out = new StringBuilder()
try {
    File file = new File(System.getProperty("karaf.etc"), fileName)
    out.append("EXISTS=").append(file.isFile()).append("\n")
    if (file.isFile()) {
        List<String> lines = file.readLines("UTF-8")
        out.append("FIRST_LINE=").append(lines.isEmpty() ? "" : lines[0]).append("\n")
        out.append("COMMENTS=").append(lines.count { it.trim().startsWith("#") }).append("\n")
        lines.findAll { !it.trim().isEmpty() && !it.trim().startsWith("#") }.each { line ->
            out.append("VALUE ").append(line.trim()).append("\n")
        }
    }
} catch (Throwable t) {
    out.append("SCRIPT_ERROR=").append(t.getClass().getName()).append(": ").append(t.getMessage()).append("\n")
}
setResult(out.toString())
