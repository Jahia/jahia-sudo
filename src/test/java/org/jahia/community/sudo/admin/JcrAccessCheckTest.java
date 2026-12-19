package org.jahia.community.sudo.admin;

import org.jahia.community.sudo.SudoConstants;
import org.jahia.services.content.JCRNodeWrapper;
import org.jahia.services.content.JCRSessionFactory;
import org.jahia.services.content.JCRSessionWrapper;
import org.jahia.services.usermanager.JahiaUser;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.MockedStatic;

import javax.jcr.PathNotFoundException;
import javax.jcr.RepositoryException;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

public class JcrAccessCheckTest {

    private final JcrAccessCheck check = new JcrAccessCheck();
    private MockedStatic<JCRSessionFactory> factories;
    private JCRSessionFactory factory;
    private JCRSessionWrapper session;
    private JCRNodeWrapper rootNode;

    @Before
    public void setUp() throws RepositoryException {
        factory = mock(JCRSessionFactory.class);
        session = mock(JCRSessionWrapper.class);
        rootNode = mock(JCRNodeWrapper.class);
        when(factory.getCurrentUserSession()).thenReturn(session);
        when(session.getNode("/")).thenReturn(rootNode);
        factories = mockStatic(JCRSessionFactory.class);
        factories.when(JCRSessionFactory::getInstance).thenReturn(factory);
    }

    @After
    public void tearDown() {
        factories.close();
    }

    @Test
    public void allowsAUserWhoHoldsThePermissionOfTheSettingsOnTheRootNode() throws RepositoryException {
        when(rootNode.hasPermission(SudoConstants.PERMISSION_SETTINGS)).thenReturn(true);

        assertTrue(check.isAllowed());
    }

    @Test
    public void refusesAUserWhoDoesNotHoldIt() throws RepositoryException {
        when(rootNode.hasPermission(SudoConstants.PERMISSION_SETTINGS)).thenReturn(false);

        assertFalse(check.isAllowed());
    }

    @Test
    public void refusesWhenTheRootNodeCannotBeRead() throws RepositoryException {
        when(session.getNode("/")).thenThrow(new PathNotFoundException("/"));

        assertFalse(check.isAllowed());
    }

    @Test
    public void refusesWhenTheCheckFailsWithARuntimeException() throws RepositoryException {
        when(rootNode.hasPermission(SudoConstants.PERMISSION_SETTINGS)).thenThrow(new IllegalStateException("closed"));

        assertFalse(check.isAllowed());
    }

    @Test
    public void refusesWhenTheCurrentUserHasNoSession() throws RepositoryException {
        when(factory.getCurrentUserSession()).thenReturn(null);

        assertFalse(check.isAllowed());
    }

    @Test
    public void namesTheUserThatTheRequestRunsAs() {
        JahiaUser user = mock(JahiaUser.class);
        when(user.getUsername()).thenReturn("alice");
        when(factory.getCurrentUser()).thenReturn(user);

        assertEquals("alice", check.currentUserName());
    }

    @Test
    public void namesNobodyWhenThereIsNoCurrentUser() {
        when(factory.getCurrentUser()).thenReturn(null);

        assertNull(check.currentUserName());
    }
}
