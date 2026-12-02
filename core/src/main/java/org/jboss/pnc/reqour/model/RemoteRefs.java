/*
 * SPDX-FileCopyrightText: Copyright © 2024 Red Hat, Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package org.jboss.pnc.reqour.model;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import lombok.Value;

/**
 * Snapshot of the tags and branches of a remote, as reported by {@code git ls-remote --tags --heads <remote>}. <br/>
 * <br/>
 * Only ref names and commit SHAs are known, no objects are downloaded, so taking the snapshot is cheap even for
 * repositories with thousands of refs. Annotated tags are resolved to the commit they point at (git's {@code ^{}}
 * line), so {@link #getTagCommits()} always maps a tag name to a commit SHA.
 */
@Value
public class RemoteRefs {

    private static final String TAGS_PREFIX = "refs/tags/";
    private static final String HEADS_PREFIX = "refs/heads/";
    private static final String PEELED_SUFFIX = "^{}";

    /**
     * Tag name -> SHA of the commit the tag points at.
     */
    Map<String, String> tagCommits;

    /**
     * Branch names.
     */
    Set<String> branches;

    /**
     * Parse the output lines of {@code git ls-remote --tags --heads <remote>}. Each line is {@code <sha>\t<ref>}; an
     * annotated tag is listed twice, once as {@code refs/tags/<name>} (the tag object) and once as
     * {@code refs/tags/<name>^{}} (the commit), and the commit wins. Unknown or malformed lines are ignored.
     */
    public static RemoteRefs parse(List<String> lsRemoteLines) {
        Map<String, String> tags = new LinkedHashMap<>();
        Map<String, String> peeledTags = new LinkedHashMap<>();
        Set<String> branches = new LinkedHashSet<>();

        for (String line : lsRemoteLines) {
            String[] parts = line.strip().split("\\s+", 2);
            if (parts.length != 2) {
                continue;
            }
            String sha = parts[0];
            String ref = parts[1];
            if (ref.startsWith(TAGS_PREFIX)) {
                String name = ref.substring(TAGS_PREFIX.length());
                if (name.endsWith(PEELED_SUFFIX)) {
                    peeledTags.put(name.substring(0, name.length() - PEELED_SUFFIX.length()), sha);
                } else {
                    tags.put(name, sha);
                }
            } else if (ref.startsWith(HEADS_PREFIX)) {
                branches.add(ref.substring(HEADS_PREFIX.length()));
            }
        }
        tags.putAll(peeledTags);

        return new RemoteRefs(Collections.unmodifiableMap(tags), Collections.unmodifiableSet(branches));
    }

    public boolean hasTag(String name) {
        return tagCommits.containsKey(name);
    }

    public boolean hasBranch(String name) {
        return branches.contains(name);
    }

    public Optional<String> commitOfTag(String name) {
        return Optional.ofNullable(tagCommits.get(name));
    }

    /**
     * Tags pointing at the given commit.
     */
    public Set<String> tagsPointingAt(String commit) {
        return tagCommits.entrySet()
                .stream()
                .filter(e -> e.getValue().equals(commit))
                .map(Map.Entry::getKey)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * Tags named after the given version, i.e. {@code <version>} itself and {@code <version>-<anything>} (which is how
     * Reqour names a tag when {@code <version>} is already taken).
     */
    public Set<String> tagsNamedAfter(String version) {
        if (version == null || version.isBlank()) {
            return Collections.emptySet();
        }
        return tagCommits.keySet()
                .stream()
                .filter(name -> name.equals(version) || name.startsWith(version + "-"))
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }
}
