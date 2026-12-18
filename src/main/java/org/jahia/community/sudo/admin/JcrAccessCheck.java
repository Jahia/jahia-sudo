package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.SudoConstants;
import org.jahia.services.content.JCRSessionFactory;
import org.jahia.services.usermanager.JahiaUser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.jcr.RepositoryException;

/**
 * Checks the permission of the settings on the root node, for the user that the request runs as.
 * Root and the members of the server group administrators hold every permission, this one too. A
 * request that an elevation runs as root holds it too.
 */
final class JcrAccessCheck implements AccessCheck {

    private static final Logger LOGGER = LoggerFactory.getLogger(JcrAccessCheck.class);
    private static final String ROOT_NODE = "/";

    @Override
    public boolean isAllowed() {
        try {
            return JCRSessionFactory.getInstance().getCurrentUserSession().getNode(ROOT_NODE)
                    .hasPermission(SudoConstants.PERMISSION_SETTINGS);
        } catch (RepositoryException | RuntimeException e) {
            // A check that cannot be made is a refusal.
            LOGGER.debug("The permission of the settings could not be checked", e);
            return false;
        }
    }

    @Override
    public String currentUserName() {
        JahiaUser user = JCRSessionFactory.getInstance().getCurrentUser();
        return user == null ? null : user.getUsername();
    }
}
