/*
 * SPDX-FileCopyrightText: Copyright © 2024 Red Hat, Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package org.jboss.pnc.reqour.adjust.config;

import io.smallrye.config.WithDefault;

/**
 * Narrow tag fetch: instead of fetching every tag (and, through the default refspec, every branch) of the downstream
 * repository, Reqour takes a {@code git ls-remote} snapshot and fetches only the tags it actually needs:
 * <ul>
 * <li>at clone time, the tags pointing at the checked-out commit (so that e.g. {@code git describe} and git-based
 * versioning plugins run by the manipulators see the same tags as before);</li>
 * <li>when pushing, the tags named after the aligned version, which are the candidates for re-using an existing tag
 * with an identical tree.</li>
 * </ul>
 * Tag-name collisions and the existence of {@code branch-reqour-*} branches are checked against the snapshot.
 */
public interface NarrowTagFetchConfig {

    /**
     * Whether narrow tag fetch is enabled. It applies to every alignment, whatever the build type or
     * repository. Disabled by default, i.e. all tags are fetched as before.
     */
    @WithDefault("false")
    boolean enabled();
}
