/*
 * Licensed to the Apache Software Foundation (ASF) under one
 * or more contributor license agreements.  See the NOTICE file
 * distributed with this work for additional information
 * regarding copyright ownership.  The ASF licenses this file
 * to you under the Apache License, Version 2.0 (the
 * "License"); you may not use this file except in compliance
 * with the License.  You may obtain a copy of the License at
 *
 *   http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */
package org.apache.maven.session.scope;

import javax.inject.Inject;
import javax.inject.Named;
import javax.inject.Singleton;

import java.nio.file.Path;
import java.util.Optional;

import org.apache.maven.SessionScoped;
import org.apache.maven.api.ProducedArtifact;
import org.apache.maven.api.Session;
import org.apache.maven.api.services.ArtifactManager;
import org.apache.maven.api.services.ProjectManager;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.impl.di.OutOfScopeException;
import org.apache.maven.internal.impl.InternalMavenSession;
import org.apache.maven.session.scope.internal.SessionScope;
import org.codehaus.plexus.PlexusContainer;
import org.codehaus.plexus.component.repository.exception.ComponentLookupException;
import org.codehaus.plexus.testing.PlexusTest;
import org.eclipse.sisu.Typed;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.when;

@PlexusTest
@ExtendWith(MockitoExtension.class)
public class SessionScopeProxyTest {

    @Mock
    Session session;

    @Inject
    SessionScope sessionScope;

    @Inject
    PlexusContainer container;

    @Test
    void coreManagersAreScopedToOneSession(
            @Mock InternalMavenSession internalSession,
            @Mock MavenSession mavenSession,
            @Mock ProducedArtifact artifact)
            throws ComponentLookupException {
        when(internalSession.getMavenSession()).thenReturn(mavenSession);
        when(artifact.key()).thenReturn("g:a:txt:1");
        Path path = Path.of("x.txt");
        ArtifactManager proxy = container.lookup(ArtifactManager.class);
        ArtifactManager artifacts;
        ProjectManager projects;
        sessionScope.enter();
        try {
            sessionScope.seed(InternalMavenSession.class, internalSession);
            artifacts = container.lookup(ArtifactManager.class);
            projects = container.lookup(ProjectManager.class);
            assertSame(artifacts, container.lookup(ArtifactManager.class));
            assertSame(projects, container.lookup(ProjectManager.class));
            proxy.setPath(artifact, path);
            assertEquals(Optional.of(path), artifacts.getPath(artifact));
        } finally {
            sessionScope.exit();
        }

        assertThrows(OutOfScopeException.class, () -> proxy.getPath(artifact));

        sessionScope.enter();
        try {
            sessionScope.seed(InternalMavenSession.class, internalSession);
            assertNotSame(artifacts, container.lookup(ArtifactManager.class));
            assertNotSame(projects, container.lookup(ProjectManager.class));
            assertTrue(proxy.getPath(artifact).isEmpty());
        } finally {
            sessionScope.exit();
        }
    }

    @Test
    void testProxiedSessionScopedBean() throws ComponentLookupException {
        ComponentLookupException e =
                assertThrows(ComponentLookupException.class, () -> container.lookup(MySingletonBean2.class));
        assertTrue(e.getMessage().matches("[\\s\\S]*: Can not set .* field .* to [\\s\\S]*"));

        MySingletonBean bean = container.lookup(MySingletonBean.class);
        assertNotNull(bean);
        assertNotNull(bean.anotherBean);
        assertSame(AnotherBean.class, bean.anotherBean.getClass());
        assertNotNull(bean.myBean);
        assertNotSame(MySessionScopedBean.class, bean.myBean.getClass());

        assertThrows(OutOfScopeException.class, () -> bean.myBean.getSession());

        sessionScope.enter();
        sessionScope.seed(Session.class, this.session);
        assertNotNull(bean.myBean.getSession());
        assertNotNull(bean.myBean.getAnotherBean());
        assertSame(AnotherBean.class, bean.myBean.getAnotherBean().getClass());
        assertThrows(TestException.class, () -> bean.myBean.throwException());
    }

    @Named
    static class MySingletonBean {
        @Inject
        @Named("scoped")
        BeanItf myBean;

        @Inject
        @Named("another")
        BeanItf2 anotherBean;
    }

    @Named
    static class MySingletonBean2 {
        @Inject
        @Named("scoped")
        MySessionScopedBean myBean;

        @Inject
        @Named("another")
        BeanItf2 anotherBean;
    }

    interface BeanItf {
        Session getSession();

        BeanItf2 getAnotherBean();

        void throwException() throws TestException;
    }

    interface BeanItf2 {}

    @Named("another")
    @Singleton
    static class AnotherBean implements BeanItf2 {}

    @Named("scoped")
    @SessionScoped
    @Typed
    static class MySessionScopedBean implements BeanItf {
        @Inject
        Session session;

        @Inject
        BeanItf2 anotherBean;

        @Override
        public Session getSession() {
            return session;
        }

        @Override
        public BeanItf2 getAnotherBean() {
            return anotherBean;
        }

        @Override
        public void throwException() throws TestException {
            throw new TestException();
        }
    }

    static class TestException extends Exception {}
}
