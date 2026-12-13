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
package org.apache.maven.testing.plugin;

import org.apache.maven.api.plugin.testing.ExpressionEvaluatorTest.ExpressionEvaluatorMojo;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Plugin configuration under {@code build/pluginManagement} is applied, with {@code build/plugins} winning.
 */
@MojoTest
class MojoExtensionPluginManagementTest {

    private static final String COORDINATES = "test:test-plugin:0.0.1-SNAPSHOT:goal";

    private static final String PLUGIN_MANAGEMENT_ONLY_POM = """
            <project>
              <groupId>customGroupId</groupId>
              <artifactId>customArtifactId</artifactId>
              <version>2.0</version>
              <build>
                <pluginManagement>
                  <plugins>
                    <plugin>
                      <groupId>test</groupId>
                      <artifactId>test-plugin</artifactId>
                      <configuration>
                        <param>managedValue</param>
                        <param2>managedValue2</param2>
                      </configuration>
                    </plugin>
                  </plugins>
                </pluginManagement>
              </build>
            </project>
            """;

    private static final String PLUGINS_OVERRIDE_PLUGIN_MANAGEMENT_POM = """
            <project>
              <groupId>customGroupId</groupId>
              <artifactId>customArtifactId</artifactId>
              <version>2.0</version>
              <build>
                <pluginManagement>
                  <plugins>
                    <plugin>
                      <groupId>test</groupId>
                      <artifactId>test-plugin</artifactId>
                      <configuration>
                        <param>managedValue</param>
                        <param2>managedValue2</param2>
                      </configuration>
                    </plugin>
                  </plugins>
                </pluginManagement>
                <plugins>
                  <plugin>
                    <groupId>test</groupId>
                    <artifactId>test-plugin</artifactId>
                    <configuration>
                      <param>explicitValue</param>
                    </configuration>
                  </plugin>
                </plugins>
              </build>
            </project>
            """;

    @Test
    void pluginManagementOnly(
            @InjectMojo(goal = COORDINATES, pom = PLUGIN_MANAGEMENT_ONLY_POM) ExpressionEvaluatorMojo mojo)
            throws Exception {
        assertEquals("managedValue", MojoExtension.getVariableValueFromObject(mojo, "param"));
        assertEquals("managedValue2", MojoExtension.getVariableValueFromObject(mojo, "param2"));
    }

    @Test
    void pluginsOverridePluginManagement(
            @InjectMojo(goal = COORDINATES, pom = PLUGINS_OVERRIDE_PLUGIN_MANAGEMENT_POM) ExpressionEvaluatorMojo mojo)
            throws Exception {
        assertEquals("explicitValue", MojoExtension.getVariableValueFromObject(mojo, "param"));
        assertEquals("managedValue2", MojoExtension.getVariableValueFromObject(mojo, "param2"));
    }
}
