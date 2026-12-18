package org.jahia.community.sudo.elevation;

import org.jahia.services.usermanager.JahiaUser;

/**
 * An elevation that is valid for the current request, with the user to run the request as.
 */
public final class ActiveElevation {

    private final Elevation elevation;
    private final JahiaUser targetUser;

    public ActiveElevation(Elevation elevation, JahiaUser targetUser) {
        this.elevation = elevation;
        this.targetUser = targetUser;
    }

    public Elevation getElevation() {
        return elevation;
    }

    public JahiaUser getTargetUser() {
        return targetUser;
    }
}
