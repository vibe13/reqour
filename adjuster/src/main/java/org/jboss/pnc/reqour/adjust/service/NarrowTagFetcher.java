/*
 * SPDX-FileCopyrightText: Copyright © 2024 Red Hat, Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package org.jboss.pnc.reqour.adjust.service;

import static org.jboss.pnc.reqour.common.utils.GitUtils.DEFAULT_REMOTE_NAME;

import java.nio.file.Path;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Set;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.jboss.pnc.reqour.adjust.config.NarrowTagFetchConfig;
import org.jboss.pnc.reqour.adjust.config.ReqourAdjusterConfig;
import org.jboss.pnc.reqour.common.GitCommands;
import org.jboss.pnc.reqour.model.ProcessContext;
import org.jboss.pnc.reqour.model.RemoteRefs;
import org.jboss.pnc.reqour.runtime.UserLogger;
import org.slf4j.Logger;

import lombok.extern.slf4j.Slf4j;

/**
 * Implements the narrow tag fetch (see {@link NarrowTagFetchConfig}).
 */
@ApplicationScoped
@Slf4j
public class NarrowTagFetcher {

    @Inject
    ReqourAdjusterConfig config;

    @Inject
    GitCommands gitCommands;

    @Inject
    @UserLogger
    Logger userLogger;

    /**
     * Whether narrow tag fetch is enabled. It applies to every alignment.
     */
    public boolean isEnabled() {
        return config.alignment().narrowTagFetch().enabled();
    }

    /**
     * Take a snapshot of the downstream repository's tags and branches.
     */
    public RemoteRefs snapshot(Path workdir) {
        RemoteRefs remoteRefs = gitCommands.listRemoteRefs(DEFAULT_REMOTE_NAME, processContext(workdir));
        userLogger.info(
                "Narrow tag fetch: remote '{}' has {} tag(s) and {} branch(es)",
                DEFAULT_REMOTE_NAME,
                remoteRefs.getTagCommits().size(),
                remoteRefs.getBranches().size());
        return remoteRefs;
    }

    /**
     * Fetch the tags pointing at the checked-out commit. This replaces {@code git fetch origin --tags}: the only tags
     * that a shallow checkout can resolve from {@code HEAD} (e.g. through {@code git describe}) are the ones pointing
     * at {@code HEAD} itself, so manipulators see the same tags as before.
     */
    public void fetchTagsPointingAtHead(Path workdir) {
        RemoteRefs remoteRefs = snapshot(workdir);
        String head = gitCommands.revParse(workdir);
        Set<String> tags = remoteRefs.tagsPointingAt(head);
        userLogger.info("Narrow tag fetch: {} tag(s) point at HEAD {}: {}", tags.size(), head, tags);
        fetchMissingTags(workdir, tags);
    }

    /**
     * Fetch those of the given tags which are not present locally yet. Fetches shallowly only if the clone is
     * shallow, so a full clone stays a full clone.
     */
    public void fetchMissingTags(Path workdir, Collection<String> tags) {
        // separate builders: reading stdout replaces the builder's stdout consumer
        Set<String> localTags = new HashSet<>(gitCommands.listTags(processContext(workdir)));
        Set<String> missing = new LinkedHashSet<>(tags);
        missing.removeAll(localTags);
        if (missing.isEmpty()) {
            log.debug("Narrow tag fetch: all {} requested tag(s) already present locally", tags.size());
            return;
        }
        gitCommands.fetchTagRefs(
                DEFAULT_REMOTE_NAME,
                missing,
                gitCommands.isShallowRepository(workdir),
                processContext(workdir));
    }

    private ProcessContext.Builder processContext(Path workdir) {
        return ProcessContext.withWorkdirAndConsumers(workdir, userLogger::info, userLogger::warn);
    }
}
