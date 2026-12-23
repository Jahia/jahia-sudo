// Gives the lines of the log of Jahia that hold a text, the newest last. The audit of the sudo
// module writes to this log.
String text = "AUDIT_TEXT"
int maxLines = 50

StringBuilder out = new StringBuilder()
try {
    File log = new File(System.getProperty("jahia.log.dir") ?: "/var/log/jahia", "jahia.log")
    List<String> found = []
    log.eachLine("UTF-8") { line ->
        if (line.contains(text)) {
            found.add(line)
        }
    }
    out.append("COUNT=").append(found.size()).append("\n")
    found.takeRight(maxLines).each { line -> out.append("LINE ").append(line).append("\n") }
} catch (Throwable t) {
    out.append("SCRIPT_ERROR=").append(t.getClass().getName()).append(": ").append(t.getMessage()).append("\n")
}
setResult(out.toString())
