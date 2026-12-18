// For the test stack only: Jahia sends its mails to the Mailpit container of the stack.
//
// Both ways of Jahia are set, because the suite runs on both sides of a change:
//  - up to Jahia 8.2.3.x, the mail service is in the core: MailService.store(MailSettings).
//  - from Jahia 8.2.4.0, the mail-service module reads the configuration org.jahia.modules.mail,
//    and store(MailSettings) keeps nothing.
// Each half does no harm on the version that ignores it.
import org.jahia.osgi.BundleUtils
import org.jahia.services.mail.MailService
import org.jahia.services.mail.MailSettings
import org.osgi.service.cm.ConfigurationAdmin

String host = "mailpit"
String port = "1025"
String sender = "jahia@sudo-e2e.localhost"
String administrator = "administrator@sudo-e2e.localhost"

MailSettings legacy = new MailSettings()
legacy.setServiceActivated(true)
legacy.setUri("smtp://" + host + ":" + port)
legacy.setFrom(sender)
legacy.setTo(administrator)
MailService.getInstance().store(legacy)

def configuration = BundleUtils.getOsgiService(ConfigurationAdmin.class, null).getConfiguration("org.jahia.modules.mail", null)
Dictionary<String, Object> properties = configuration.getProperties() ?: new Hashtable<String, Object>()
properties.put("disabled", "false")
properties.put("smtp.host", host)
properties.put("smtp.port", port)
properties.put("smtp.auth", "false")
properties.put("smtp.starttls", "false")
properties.put("smtp.ssl", "false")
properties.put("default.from", sender)
properties.put("default.recipient", administrator)
configuration.update(properties)

log.info("jahia-sudo: the mails of the test stack go to " + host + ":" + port)
