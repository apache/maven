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
package org.apache.maven.impl.model;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.apache.maven.api.Constants;
import org.apache.maven.api.Packaging;
import org.apache.maven.api.di.Inject;
import org.apache.maven.api.di.Named;
import org.apache.maven.api.di.Singleton;
import org.apache.maven.api.feature.Features;
import org.apache.maven.api.model.Build;
import org.apache.maven.api.model.Model;
import org.apache.maven.api.model.Plugin;
import org.apache.maven.api.model.PluginContainer;
import org.apache.maven.api.model.PluginExecution;
import org.apache.maven.api.model.PluginManagement;
import org.apache.maven.api.services.BuilderProblem.Severity;
import org.apache.maven.api.services.LifecycleRegistry;
import org.apache.maven.api.services.ModelBuilderRequest;
import org.apache.maven.api.services.ModelProblem.Version;
import org.apache.maven.api.services.ModelProblemCollector;
import org.apache.maven.api.services.PackagingRegistry;
import org.apache.maven.api.services.model.LifecycleBindingsInjector;

/**
 * Handles injection of plugin executions induced by the lifecycle bindings for a packaging.
 *
 */
@Named
@Singleton
public class DefaultLifecycleBindingsInjector implements LifecycleBindingsInjector {

    private final LifecycleRegistry lifecycleRegistry;
    private final PackagingRegistry packagingRegistry;

    @Inject
    public DefaultLifecycleBindingsInjector(LifecycleRegistry lifecycleRegistry, PackagingRegistry packagingRegistry) {
        this.lifecycleRegistry = lifecycleRegistry;
        this.packagingRegistry = packagingRegistry;
    }

    @Override
    public Model injectLifecycleBindings(Model model, ModelBuilderRequest request, ModelProblemCollector problems) {
        String packagingId = model.getPackaging();
        Packaging packaging = packagingRegistry.lookup(packagingId).orElse(null);
        if (packaging == null) {
            problems.add(
                    Severity.ERROR, Version.BASE, "Unknown packaging: " + packagingId, model.getLocation("packaging"));
            return model;
        } else {
            Map<String, PluginContainer> plugins = new HashMap<>(packaging.plugins());
            lifecycleRegistry.stream()
                    .filter(lf -> !plugins.containsKey(lf.id()))
                    .forEach(lf -> plugins.put(
                            lf.id(),
                            PluginContainer.newBuilder()
                                    .plugins(lf.phases().stream()
                                            .flatMap(phase -> phase.plugins().stream())
                                            .toList())
                                    .build()));
            Map<Plugin, Plugin> allPlugins = new LinkedHashMap<>();
            plugins.values().stream().flatMap(pc -> pc.getPlugins().stream()).forEach(p -> addPlugin(allPlugins, p));
            Model lifecycleModel = Model.newBuilder()
                    .build(Build.newBuilder().plugins(allPlugins.values()).build())
                    .build();
            boolean warn = request == null
                    || Features.warnOnCrossLifecycleManagedExecution(
                            request.getUserProperties()
                                            .containsKey(Constants.MAVEN_WARN_CROSS_LIFECYCLE_MANAGED_EXECUTION)
                                    ? request.getUserProperties()
                                    : request.getSystemProperties());
            return new LifecycleBindingsMerger(getPhaseToLifecycleMap(), warn ? problems : null)
                    .merge(model, lifecycleModel);
        }
    }

    private Map<String, String> getPhaseToLifecycleMap() {
        // Extensions may register lifecycles after this injector is constructed, so do not cache this map.
        // Include aliases, as DefaultLifecycles does for the legacy model injector.
        Map<String, String> phaseToLifecycle = new HashMap<>();
        lifecycleRegistry.stream().forEach(lifecycle -> {
            lifecycleRegistry.computePhases(lifecycle).forEach(phase -> phaseToLifecycle.put(phase, lifecycle.id()));
            lifecycle.aliases().forEach(alias -> phaseToLifecycle.put(alias.v3Phase(), lifecycle.id()));
        });
        return phaseToLifecycle;
    }

    private void addPlugin(Map<Plugin, Plugin> plugins, Plugin plugin) {
        Plugin cur = plugins.putIfAbsent(plugin, plugin);
        if (cur != null) {
            Map<String, PluginExecution> execs = new LinkedHashMap<>();
            cur.getExecutions().forEach(e -> execs.put(e.getId(), e));
            plugin.getExecutions().forEach(e -> {
                int i = 0;
                String id = e.getId();
                while (execs.putIfAbsent(id, e.withId(id)) != null) {
                    id = e.getId() + "-" + (++i);
                }
            });
            Plugin merged = cur.withExecutions(execs.values());
            plugins.put(merged, merged);
        }
    }

    /**
     *  The domain-specific model merger for lifecycle bindings
     */
    protected static class LifecycleBindingsMerger extends MavenModelMerger {

        private static final String PLUGIN_MANAGEMENT = "plugin-management";

        private final Map<String, String> phaseToLifecycle;
        private final ModelProblemCollector problems;

        LifecycleBindingsMerger(Map<String, String> phaseToLifecycle, ModelProblemCollector problems) {
            this.phaseToLifecycle = phaseToLifecycle;
            this.problems = problems;
        }

        public Model merge(Model target, Model source) {
            Build targetBuild = target.getBuild();
            if (targetBuild == null) {
                targetBuild = Build.newInstance();
            }

            Map<Object, Object> context =
                    Collections.singletonMap(PLUGIN_MANAGEMENT, targetBuild.getPluginManagement());

            Build.Builder builder = Build.newBuilder(targetBuild);
            mergePluginContainer_Plugins(builder, targetBuild, source.getBuild(), false, context);

            return target.withBuild(builder.build());
        }

        @SuppressWarnings({"checkstyle:methodname"})
        @Override
        protected void mergePluginContainer_Plugins(
                PluginContainer.Builder builder,
                PluginContainer target,
                PluginContainer source,
                boolean sourceDominant,
                Map<Object, Object> context) {
            List<Plugin> src = source.getPlugins();
            if (!src.isEmpty()) {
                List<Plugin> tgt = target.getPlugins();

                Map<Object, Plugin> merged = new LinkedHashMap<>((src.size() + tgt.size()) * 2);

                for (Plugin element : tgt) {
                    Object key = getPluginKey().apply(element);
                    merged.put(key, element);
                }

                Map<Object, Plugin> added = new LinkedHashMap<>();

                for (Plugin element : src) {
                    Object key = getPluginKey().apply(element);
                    Plugin existing = merged.get(key);
                    if (existing != null) {
                        element = mergePlugin(existing, element, sourceDominant, context);
                    } else {
                        added.put(key, element);
                    }
                    merged.put(key, element);
                }

                if (!added.isEmpty()) {
                    PluginManagement pluginMgmt = (PluginManagement) context.get(PLUGIN_MANAGEMENT);
                    if (pluginMgmt != null) {
                        for (Plugin managedPlugin : pluginMgmt.getPlugins()) {
                            Object key = getPluginKey().apply(managedPlugin);
                            Plugin addedPlugin = added.get(key);
                            if (addedPlugin != null) {
                                merged.put(key, mergePluginManagement(addedPlugin, managedPlugin, sourceDominant));
                            }
                        }
                    }
                }

                List<Plugin> result = new ArrayList<>(merged.values());

                builder.plugins(result);
            }
        }

        private Plugin mergePluginManagement(Plugin lifecyclePlugin, Plugin managedPlugin, boolean sourceDominant) {
            List<PluginExecution> filtered = managedPlugin.getExecutions().stream()
                    .filter(execution -> {
                        if (isFromSameLifecycle(lifecyclePlugin, execution)) {
                            return true;
                        }
                        if (problems != null) {
                            problems.add(
                                    Severity.WARNING,
                                    Version.BASE,
                                    "Managed execution '" + execution.getId() + "' of plugin '"
                                            + managedPlugin.getGroupId() + ":" + managedPlugin.getArtifactId()
                                            + "' is bound to phase '" + execution.getPhase()
                                            + "' which belongs to a different lifecycle than the one currently"
                                            + " executing. The execution will not run because the plugin is"
                                            + " introduced only by lifecycle bindings."
                                            + " Declare the plugin in <build><plugins> to apply all its"
                                            + " managed executions unconditionally, or set"
                                            + " -Dmaven.warn.crossLifecycleManagedExecution=false to suppress"
                                            + " this warning.",
                                    execution.getLocation(""));
                        }
                        return false;
                    })
                    .toList();
            Plugin filteredManagedPlugin = managedPlugin.withExecutions(filtered);
            return mergePlugin(filteredManagedPlugin, lifecyclePlugin, sourceDominant, Collections.emptyMap());
        }

        private boolean isFromSameLifecycle(Plugin lifecyclePlugin, PluginExecution managedExecution) {
            String managedPhase = managedExecution.getPhase();
            if (managedPhase == null) {
                return true;
            }

            String managedLifecycle = phaseToLifecycle.get(managedPhase);
            // An unregistered phase has no known lifecycle; retain it only for an exact phase match.
            return lifecyclePlugin.getExecutions().stream()
                    .anyMatch(execution -> managedPhase.equals(execution.getPhase())
                            || managedLifecycle != null
                                    && managedLifecycle.equals(phaseToLifecycle.get(execution.getPhase())));
        }

        @Override
        protected void mergePluginExecution_Priority(
                PluginExecution.Builder builder,
                PluginExecution target,
                PluginExecution source,
                boolean sourceDominant,
                Map<Object, Object> context) {
            if (target.getPriority() > source.getPriority()) {
                builder.priority(source.getPriority());
                builder.location("priority", source.getLocation("priority"));
            }
        }
        // mergePluginExecution_Priority( builder, target, source, sourceDominant, context );
    }
}
