/*
 * SPDX-FileCopyrightText: Copyright © 2024 Red Hat, Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package org.jboss.pnc.reqour.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

class RemoteRefsTest {

    private static final String HEAD = "866ca1c85a93f9ffea9d5f3c7bbc816da865fb63";
    private static final String OTHER = "db723d48cf3473bfadffec4b6881f5b357ff529a";
    private static final String TAG_OBJECT = "1111111111111111111111111111111111111111";

    private static final RemoteRefs REFS = RemoteRefs.parse(
            List.of(
                    HEAD + "\trefs/heads/branch-reqour-1.12.461-" + HEAD,
                    TAG_OBJECT + "\trefs/tags/1.12.461",
                    HEAD + "\trefs/tags/1.12.461^{}",
                    HEAD + "\trefs/tags/lightweight-at-head",
                    OTHER + "\trefs/tags/1.12.461-db723d48",
                    OTHER + "\trefs/tags/1.12.4610",
                    OTHER + "\trefs/tags/1.12.46",
                    "",
                    "malformed-line",
                    OTHER + "\trefs/pull/1/head"));

    @Test
    void parse_annotatedTag_resolvesToCommit() {
        assertThat(REFS.commitOfTag("1.12.461")).contains(HEAD);
    }

    @Test
    void parse_ignoresMalformedLinesAndOtherRefs() {
        assertThat(REFS.getTagCommits()).hasSize(5);
        assertThat(REFS.getBranches()).containsExactly("branch-reqour-1.12.461-" + HEAD);
    }

    @Test
    void tagsPointingAt_returnsAnnotatedAndLightweightTags() {
        assertThat(REFS.tagsPointingAt(HEAD)).containsExactlyInAnyOrder("1.12.461", "lightweight-at-head");
    }

    @Test
    void tagsNamedAfter_matchesVersionAndDashSuffixedNamesOnly() {
        assertThat(REFS.tagsNamedAfter("1.12.461")).containsExactlyInAnyOrder("1.12.461", "1.12.461-db723d48");
    }

    @Test
    void tagsNamedAfter_blankVersion_returnsNothing() {
        assertThat(REFS.tagsNamedAfter(null)).isEmpty();
        assertThat(REFS.tagsNamedAfter(" ")).isEmpty();
    }

    @Test
    void hasTagAndHasBranch() {
        assertThat(REFS.hasTag("1.12.461-db723d48")).isTrue();
        assertThat(REFS.hasTag("1.12.462")).isFalse();
        assertThat(REFS.hasBranch("branch-reqour-1.12.461-" + HEAD)).isTrue();
        assertThat(REFS.hasBranch("main")).isFalse();
    }
}
