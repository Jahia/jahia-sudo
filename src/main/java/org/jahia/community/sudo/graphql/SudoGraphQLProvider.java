package org.jahia.community.sudo.graphql;

import org.jahia.modules.graphql.provider.dxm.DXGraphQLExtensionsProvider;
import org.osgi.service.component.annotations.Component;

/**
 * Tells the GraphQL provider to scan this bundle for schema extensions.
 */
@Component(service = DXGraphQLExtensionsProvider.class, immediate = true)
public class SudoGraphQLProvider implements DXGraphQLExtensionsProvider {
}
