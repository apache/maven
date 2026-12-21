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
package org.apache.maven.internal.compat.interactivity;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

import com.google.inject.Inject;
import org.apache.maven.jline.MessageUtils;
import org.codehaus.plexus.components.interactivity.InputHandler;
import org.codehaus.plexus.testing.PlexusTest;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

@PlexusTest
public class LegacyPlexusInteractivityTest {
    @Inject
    private InputHandler inputHandler;

    @Test // https://github.com/apache/maven/issues/14217
    void testReadEmptyLine() throws IOException {
        byte[] input = "\nHello World\n".getBytes(StandardCharsets.UTF_8);
        MessageUtils.systemUninstall();
        try {
            MessageUtils.systemInstall(
                    builder -> builder.system(false)
                            .provider("exec")
                            .streams(new ByteArrayInputStream(input), OutputStream.nullOutputStream()),
                    true);
            assertEquals("", inputHandler.readLine(), "empty line should be readable");
            assertEquals("Hello World", inputHandler.readLine(), "additional lines should be readable");
        } finally {
            MessageUtils.systemUninstall();
        }
    }
}
