// Reports what runs on the server: the bundle, its service and the proofs that it can check.
import org.jahia.osgi.BundleUtils
import org.osgi.framework.Bundle

StringBuilder out = new StringBuilder()
try {
    Bundle bundle = BundleUtils.getBundleBySymbolicName("jahia-sudo", null)
    out.append("BUNDLE=").append(bundle == null ? "MISSING" : (bundle.getState() == Bundle.ACTIVE ? "ACTIVE" : "NOT_ACTIVE"))
            .append("\n")
    def service = BundleUtils.getOsgiService("org.jahia.community.sudo.elevation.ElevationService", null)
    out.append("SERVICE=").append(service == null ? "MISSING" : "PRESENT").append("\n")
    if (service != null) {
        out.append("PROOFS=").append(service.getProofTypes().join(",")).append("\n")
        def settings = service.getSettings()
        out.append("DURATION=").append(settings.getDurationSeconds()).append("\n")
        out.append("MAX_ATTEMPTS=").append(settings.getMaxAttempts()).append("\n")
        out.append("RULES=").append(settings.getRules().size()).append("\n")
    }
} catch (Throwable t) {
    out.append("SCRIPT_ERROR=").append(t.getClass().getName()).append(": ").append(t.getMessage()).append("\n")
}
setResult(out.toString())
