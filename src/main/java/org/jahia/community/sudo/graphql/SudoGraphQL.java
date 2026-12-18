package org.jahia.community.sudo.graphql;

import graphql.schema.DataFetchingEnvironment;
import org.jahia.community.sudo.admin.SettingsAdminService;
import org.jahia.community.sudo.elevation.ElevationService;
import org.jahia.modules.graphql.provider.dxm.DataFetchingException;
import org.jahia.modules.graphql.provider.dxm.util.ContextUtil;
import org.jahia.osgi.BundleUtils;

import javax.servlet.http.HttpServletRequest;

/**
 * What the GraphQL types of the module need from their environment.
 */
final class SudoGraphQL {

    private SudoGraphQL() {
        // static helpers only
    }

    static ElevationService service() {
        ElevationService service = BundleUtils.getOsgiService(ElevationService.class, null);
        if (service == null) {
            throw new DataFetchingException("The sudo service is not available");
        }
        return service;
    }

    static SettingsAdminService settingsService() {
        SettingsAdminService service = BundleUtils.getOsgiService(SettingsAdminService.class, null);
        if (service == null) {
            throw new DataFetchingException("The sudo service is not available");
        }
        return service;
    }

    static HttpServletRequest request(DataFetchingEnvironment environment) {
        HttpServletRequest request = ContextUtil.getHttpServletRequest(environment.getGraphQlContext());
        if (request == null) {
            throw new DataFetchingException("Sudo needs an HTTP request");
        }
        return request;
    }
}
