package org.jahia.community.sudo.graphql;

import org.jahia.modules.graphql.provider.dxm.DataFetchingException;

/**
 * The answer of the settings API to a user without the permission of the settings. The message is
 * the same for every case, and the answer holds no setting, no rule and no warning.
 */
public class SudoAccessDeniedException extends DataFetchingException {

    private static final long serialVersionUID = 1L;

    public SudoAccessDeniedException() {
        super("Access denied");
    }
}
