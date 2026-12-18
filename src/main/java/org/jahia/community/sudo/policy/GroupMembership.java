package org.jahia.community.sudo.policy;

import org.jahia.services.usermanager.JahiaUser;

/**
 * Answers whether a user belongs to a group. Kept apart from the policy so that the policy has no
 * dependency on the Jahia services.
 */
@FunctionalInterface
public interface GroupMembership {

    /**
     * @param user      the user
     * @param groupName name of the group
     * @param siteKey   key of the site of the group, null for a global group
     * @return true if the user is a member of the group, directly or through another group
     */
    boolean isMember(JahiaUser user, String groupName, String siteKey);
}
