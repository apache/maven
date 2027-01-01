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
package org.apache.maven.internal.impl;

import java.nio.file.Path;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import org.apache.maven.RepositoryUtils;
import org.apache.maven.api.BuildInvocation;
import org.apache.maven.api.Project;
import org.apache.maven.api.RemoteRepository;
import org.apache.maven.api.Session;
import org.apache.maven.api.Version;
import org.apache.maven.api.annotations.Nonnull;
import org.apache.maven.api.annotations.Nullable;
import org.apache.maven.api.model.Model;
import org.apache.maven.api.services.Lookup;
import org.apache.maven.api.services.LookupException;
import org.apache.maven.api.services.MavenException;
import org.apache.maven.api.services.RequestTrace;
import org.apache.maven.api.settings.Settings;
import org.apache.maven.api.toolchain.ToolchainModel;
import org.apache.maven.artifact.Artifact;
import org.apache.maven.artifact.repository.ArtifactRepository;
import org.apache.maven.bridge.MavenRepositorySystem;
import org.apache.maven.execution.MavenSession;
import org.apache.maven.impl.AbstractSession;
import org.apache.maven.impl.DefaultRemoteRepository;
import org.apache.maven.impl.MutableProject;
import org.apache.maven.impl.PropertiesAsMap;
import org.apache.maven.internal.build.DefaultBuildInvocation;
import org.apache.maven.plugin.MojoExecution;
import org.apache.maven.plugin.descriptor.MojoDescriptor;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.project.MavenProject;
import org.apache.maven.rtinfo.RuntimeInformation;
import org.eclipse.aether.RepositorySystem;
import org.eclipse.aether.RepositorySystemSession;

import static java.util.Objects.requireNonNull;
import static org.apache.maven.internal.impl.CoreUtils.map;

public class DefaultSession extends AbstractSession implements InternalMavenSession {

    private final MavenSession mavenSession;
    private final MavenRepositorySystem mavenRepositorySystem;
    private final RuntimeInformation runtimeInformation;
    private final ProjectRegistry projects;
    private final Object buildInvocationLock = new Object();
    private volatile BuildInvocation buildInvocation;

    @SuppressWarnings("checkstyle:ParameterNumber")
    public DefaultSession(
            @Nonnull MavenSession session,
            @Nonnull RepositorySystem repositorySystem,
            @Nullable List<RemoteRepository> remoteRepositories,
            @Nonnull MavenRepositorySystem mavenRepositorySystem,
            @Nonnull Lookup lookup,
            @Nonnull RuntimeInformation runtimeInformation) {
        this(session, repositorySystem, remoteRepositories, mavenRepositorySystem, lookup, runtimeInformation, null);
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    protected DefaultSession(
            @Nonnull MavenSession session,
            @Nonnull RepositorySystem repositorySystem,
            @Nullable List<RemoteRepository> remoteRepositories,
            @Nonnull MavenRepositorySystem mavenRepositorySystem,
            @Nonnull Lookup lookup,
            @Nonnull RuntimeInformation runtimeInformation,
            @Nullable RequestTrace context) {
        this(
                session,
                repositorySystem,
                remoteRepositories,
                mavenRepositorySystem,
                lookup,
                runtimeInformation,
                context,
                new ProjectRegistry());
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    protected DefaultSession(
            @Nonnull MavenSession session,
            @Nonnull RepositorySystem repositorySystem,
            @Nullable List<RemoteRepository> remoteRepositories,
            @Nonnull MavenRepositorySystem mavenRepositorySystem,
            @Nonnull Lookup lookup,
            @Nonnull RuntimeInformation runtimeInformation,
            @Nullable RequestTrace context,
            @Nonnull DefaultSession original) {
        this(
                session,
                repositorySystem,
                remoteRepositories,
                mavenRepositorySystem,
                lookup,
                runtimeInformation,
                context,
                original.projects);
    }

    @SuppressWarnings("checkstyle:ParameterNumber")
    private DefaultSession(
            @Nonnull MavenSession session,
            @Nonnull RepositorySystem repositorySystem,
            @Nullable List<RemoteRepository> remoteRepositories,
            @Nonnull MavenRepositorySystem mavenRepositorySystem,
            @Nonnull Lookup lookup,
            @Nonnull RuntimeInformation runtimeInformation,
            @Nullable RequestTrace context,
            @Nonnull ProjectRegistry projects) {
        super(
                requireNonNull(session).getRepositorySession(),
                repositorySystem,
                remoteRepositories,
                remoteRepositories == null
                        ? map(session.getRequest().getRemoteRepositories(), RepositoryUtils::toRepo)
                        : null,
                lookup,
                context);
        this.mavenSession = session;
        this.mavenRepositorySystem = mavenRepositorySystem;
        this.runtimeInformation = runtimeInformation;
        this.projects = projects;
    }

    @Override
    public MavenSession getMavenSession() {
        if (mavenSession == null) {
            throw new IllegalArgumentException("Found null mavenSession on session " + this);
        }
        return mavenSession;
    }

    @Override
    public List<Project> getProjects(List<MavenProject> projects) {
        return projects == null ? null : map(projects, this::getProject);
    }

    @Override
    public Project getProject(MavenProject project) {
        if (project == null || project.getBasedir() == null) {
            return null;
        }
        synchronized (projects) {
            MutableProject mutableProject = projects.allProjects.get(project);
            if (mutableProject == null) {
                mutableProject = project.getMutableProject();
                if (mutableProject.projectOrNull() == null) {
                    mutableProject.initialize(LegacyProjectAdapter.snapshot(this, project));
                }
                // Migrate artifacts that were attached before this project was registered in a session.
                // Route through MavenProject.addAttachedArtifact() so the v3 artifact cache is
                // populated — this preserves TransformedArtifact instances (e.g. the consumer POM)
                // that lazily regenerate their file on getFile().
                List<Artifact> legacyArtifacts = project.drainLegacyAttachedArtifacts();
                if (!legacyArtifacts.isEmpty()) {
                    for (Artifact a : legacyArtifacts) {
                        project.addAttachedArtifact(a);
                    }
                }
                projects.allProjects.put(project, mutableProject);
                projects.legacyProjects.put(mutableProject, project);
                projects.projectStates.put(mutableProject.project(), mutableProject);
            }
            return mutableProject.project();
        }
    }

    @Override
    public MavenProject getMavenProject(Project project) {
        synchronized (projects) {
            MutableProject mutableProject = projects.projectStates.get(project);
            return requireNonNull(
                    projects.legacyProjects.get(mutableProject), "project is not associated with session");
        }
    }

    @Override
    public MutableProject getMutableProject(Project project) {
        synchronized (projects) {
            return requireNonNull(projects.projectStates.get(project), "project is not associated with session");
        }
    }

    @Override
    public Project replaceProjectModel(Project project, Model model) {
        requireNonNull(project, "project cannot be null");
        requireNonNull(model, "model cannot be null");
        synchronized (projects) {
            MutableProject mutableProject =
                    requireNonNull(projects.projectStates.get(project), "project is not associated with session");
            DefaultProject replacement = ((DefaultProject) project).withModel(model);
            mutableProject.replace(project, replacement);
            // Retain old snapshots so callers holding them can still resolve the stable project identity.
            projects.projectStates.put(replacement, mutableProject);
            requireNonNull(projects.legacyProjects.get(mutableProject), "project is not associated with session")
                    .setModel(new org.apache.maven.model.Model(model));
            return replacement;
        }
    }

    @Override
    public List<ArtifactRepository> toArtifactRepositories(List<RemoteRepository> repositories) {
        return repositories == null ? null : map(repositories, this::toArtifactRepository);
    }

    @Nonnull
    @Override
    public Settings getSettings() {
        return getMavenSession().getSettings().getDelegate();
    }

    @Nonnull
    @Override
    public Collection<ToolchainModel> getToolchains() {
        return getMavenSession().getRequest().getToolchains().values().stream()
                .flatMap(Collection::stream)
                .map(org.apache.maven.toolchain.model.ToolchainModel::getDelegate)
                .toList();
    }

    @Nonnull
    @Override
    public Map<String, String> getUserProperties() {
        return Collections.unmodifiableMap(new PropertiesAsMap(getMavenSession().getUserProperties()));
    }

    @Nonnull
    @Override
    public Map<String, String> getSystemProperties() {
        return Collections.unmodifiableMap(new PropertiesAsMap(getMavenSession().getSystemProperties()));
    }

    @Nonnull
    @Override
    public Map<String, String> getEffectiveProperties(@Nullable Project project) {
        HashMap<String, String> result = new HashMap<>(getSystemProperties());
        if (project != null) {
            result.putAll(project.getModel().getProperties());
        }
        result.putAll(getUserProperties());
        return result;
    }

    @Nonnull
    @Override
    public Version getMavenVersion() {
        return parseVersion(runtimeInformation.getMavenVersion());
    }

    @Nonnull
    @Override
    public BuildInvocation buildInvocation() {
        if (buildInvocation == null) {
            synchronized (buildInvocationLock) {
                if (buildInvocation == null) {
                    buildInvocation = DefaultBuildInvocation.from(getMavenSession());
                }
            }
        }
        return buildInvocation;
    }

    @Nonnull
    @Override
    public Instant getStartTime() {
        return getMavenSession().getRequest().getStartInstant();
    }

    @Override
    public Path getRootDirectory() {
        return getMavenSession().getRequest().getRootDirectory();
    }

    @Override
    public Path getTopDirectory() {
        return getMavenSession().getRequest().getTopDirectory();
    }

    @Nonnull
    @Override
    public List<Project> getProjects() {
        return getProjects(getMavenSession().getProjects());
    }

    @Nonnull
    @Override
    public Map<String, Object> getPluginContext(Project project) {
        requireNonNull(project, "project" + " cannot be null");
        try {
            MojoExecution mojoExecution = lookup.lookup(MojoExecution.class);
            MojoDescriptor mojoDescriptor = mojoExecution.getMojoDescriptor();
            PluginDescriptor pluginDescriptor = mojoDescriptor.getPluginDescriptor();
            return getMavenSession().getPluginContext(pluginDescriptor, getMavenProject(project));
        } catch (LookupException e) {
            throw new MavenException("The PluginContext is only available during a mojo execution", e);
        }
    }

    @Override
    protected Session newSession(
            RepositorySystemSession repoSession, List<RemoteRepository> repositories, RequestTrace context) {
        MavenSession t = getMavenSession();
        final MavenSession ms = requireNonNull(t);
        final MavenSession mss;
        if (repoSession != ms.getRepositorySession()) {
            mss = new MavenSession(repoSession, ms.getRequest(), ms.getResult());
        } else {
            mss = ms;
        }
        return newSession(mss, repositories, context);
    }

    protected Session newSession(MavenSession mavenSession, List<RemoteRepository> repositories, RequestTrace context) {
        return new DefaultSession(
                requireNonNull(mavenSession),
                getRepositorySystem(),
                repositories,
                mavenRepositorySystem,
                lookup,
                runtimeInformation,
                context,
                projects);
    }

    private static final class ProjectRegistry {
        // Identity mappings intentionally retain temporary forked project clones for the session lifetime.
        private final Map<MavenProject, MutableProject> allProjects = new IdentityHashMap<>();
        private final Map<MutableProject, MavenProject> legacyProjects = new IdentityHashMap<>();
        private final Map<Project, MutableProject> projectStates = new IdentityHashMap<>();
    }

    @Override
    public ArtifactRepository toArtifactRepository(RemoteRepository repository) {
        if (repository instanceof DefaultRemoteRepository defaultRemoteRepository) {
            org.eclipse.aether.repository.RemoteRepository rr = defaultRemoteRepository.getRepository();

            try {
                return mavenRepositorySystem.createRepository(
                        rr.getUrl(),
                        rr.getId(),
                        rr.getPolicy(false).isEnabled(),
                        rr.getPolicy(false).getUpdatePolicy(),
                        rr.getPolicy(true).isEnabled(),
                        rr.getPolicy(true).getUpdatePolicy(),
                        rr.getPolicy(false).getChecksumPolicy());

            } catch (Exception e) {
                throw new RuntimeException("Unable to create repository", e);
            }
        } else {
            // TODO
            throw new UnsupportedOperationException("Not yet implemented");
        }
    }
}
