/*
 * SPDX-FileCopyrightText: Copyright © 2024 Red Hat, Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package org.jboss.pnc.reqour.adjust.profile;

import java.util.Map;

import io.quarkus.test.junit.QuarkusTestProfile;

public class WithNarrowTagFetch implements QuarkusTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
        return Map.of("reqour.adjuster.alignment.narrow-tag-fetch.enabled", "true");
    }
}
