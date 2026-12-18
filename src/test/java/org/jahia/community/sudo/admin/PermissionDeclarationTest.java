package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.SudoConstants;
import org.junit.BeforeClass;
import org.junit.Test;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;

/**
 * The permission of the settings page sits where no role of Jahia holds it, so that no role gives it
 * until an operator adds it to a role. A role that holds a permission holds all its children. Root
 * and the members of the server group administrators have it anyway: Jahia grants them every
 * permission before it looks at the roles.
 */
public class PermissionDeclarationTest {

    /**
     * Every permission that a role of Jahia 8.2 holds, from the j:permissionNames of
     * WEB-INF/etc/repository/root-roles.xml (server-administrator: repository-permissions admin publish).
     */
    private static final Set<String> PERMISSIONS_OF_THE_CORE_ROLES = new HashSet<>(Arrays.asList(
            "repository-permissions", "admin", "publish", "systemToolsAccess", "provisioningAccess",
            "site-admin", "managers", "engineTabs", "components", "jContent", "jContentActions", "jContentAccess",
            "pageComposerAccess", "templates", "adminTemplates", "developerToolsAccess", "studioMode",
            "useComponent", "wysiwyg-editor-toolbar", "workflow-tasks", "workflow-dashboard-access",
            "view-basic-wysiwyg-editor", "view-full-wysiwyg-editor", "viewContentTypeRestrictionTab",
            "viewCategoriesTab", "viewContentTab", "viewLayoutTab", "viewMetadataTab", "viewOptionsTab", "viewSeoTab",
            "viewVisibilityTab", "dashboardAccess", "api-access"));

    private static Element root;

    @BeforeClass
    public static void readTheDeclaration() throws Exception {
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        Document document = factory.newDocumentBuilder().parse(new File("src/main/import/permissions.xml"));
        root = document.getDocumentElement();
    }

    private static List<String> pathTo(Element element, String name, List<String> path) {
        for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
            if (child instanceof Element) {
                List<String> childPath = new ArrayList<>(path);
                childPath.add(child.getNodeName());
                if (name.equals(child.getNodeName())) {
                    return childPath;
                }
                List<String> found = pathTo((Element) child, name, childPath);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    @Test
    public void theModuleDeclaresThePermissionOfThePageAtTheTopOfTheTree() {
        assertEquals("permissions", root.getNodeName());
        List<String> path = pathTo(root, SudoConstants.PERMISSION_SETTINGS, new ArrayList<>());

        assertNotNull("permissions.xml declares " + SudoConstants.PERMISSION_SETTINGS, path);
        assertEquals("a direct child of /permissions, outside admin and repository-permissions",
                List.of(SudoConstants.PERMISSION_SETTINGS), path);
    }

    @Test
    public void noRoleOfJahiaHoldsThePermissionOrAParentOfIt() {
        List<String> ancestorsAndSelf = new ArrayList<>(List.of("permissions"));
        ancestorsAndSelf.addAll(pathTo(root, SudoConstants.PERMISSION_SETTINGS, new ArrayList<>()));

        for (String permission : ancestorsAndSelf) {
            assertFalse(permission + " is held by a role of Jahia", PERMISSIONS_OF_THE_CORE_ROLES.contains(permission));
        }
    }

    @Test
    public void thePermissionHasNoChildToGrantByAccident() {
        Element permission = (Element) root.getElementsByTagName(SudoConstants.PERMISSION_SETTINGS).item(0);

        assertEquals(0, permission.getElementsByTagName("*").getLength());
        assertEquals("jnt:permission", permission.getAttribute("jcr:primaryType"));
    }
}
