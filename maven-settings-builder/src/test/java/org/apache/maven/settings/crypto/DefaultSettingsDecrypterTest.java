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
package org.apache.maven.settings.crypto;

import org.apache.maven.settings.Server;
import org.apache.maven.settings.TokenHeader;
import org.junit.jupiter.api.Test;
import org.sonatype.plexus.components.sec.dispatcher.SecDispatcherException;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DefaultSettingsDecrypterTest {

    @Test
    void tokenIsDecrypted() {
        DefaultSettingsDecrypter decrypter = new DefaultSettingsDecrypter(s -> s == null ? null : "plain:" + s);
        Server server = new Server();
        server.setId("internal");
        server.setToken("{token}");
        TokenHeader tokenHeader = new TokenHeader();
        tokenHeader.setName("Private-Token");
        tokenHeader.setValue("{header}");
        server.addTokenHeader(tokenHeader);

        SettingsDecryptionResult result = decrypter.decrypt(new DefaultSettingsDecryptionRequest(server));

        assertTrue(result.getProblems().isEmpty());
        assertEquals("plain:{token}", result.getServer().getToken());
        assertEquals(
                "plain:{header}", result.getServer().getTokenHeaders().get(0).getValue());
        assertEquals("{token}", server.getToken(), "the request server must not be modified");
        assertEquals("{header}", tokenHeader.getValue(), "the request server must not be modified");
    }

    @Test
    void tokenDecryptionFailureIsReported() {
        DefaultSettingsDecrypter decrypter = new DefaultSettingsDecrypter(s -> {
            if (s != null) {
                throw new SecDispatcherException("boom");
            }
            return null;
        });
        Server server = new Server();
        server.setId("internal");
        server.setToken("{token}");
        TokenHeader tokenHeader = new TokenHeader();
        tokenHeader.setName("Private-Token");
        tokenHeader.setValue("{header}");
        server.addTokenHeader(tokenHeader);

        SettingsDecryptionResult result = decrypter.decrypt(new DefaultSettingsDecryptionRequest(server));

        assertEquals(2, result.getProblems().size());
        assertEquals(
                "Failed to decrypt token for server internal: boom",
                result.getProblems().get(0).getMessage());
        assertEquals(
                "Failed to decrypt token header Private-Token for server internal: boom",
                result.getProblems().get(1).getMessage());
    }
}
