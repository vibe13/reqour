/*
 * SPDX-FileCopyrightText: Copyright © 2024 Red Hat, Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package org.jboss.pnc.reqour.adjust.service;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import jakarta.enterprise.context.ApplicationScoped;
import jakarta.inject.Inject;

import org.jboss.pnc.api.enums.BuildType;
import org.jboss.pnc.api.reqour.dto.AdjustRequest;
import org.jboss.pnc.api.reqour.dto.ManipulatorResult;
import org.jboss.pnc.reqour.adjust.model.AdjustmentPushResult;
import org.jboss.pnc.reqour.adjust.utils.CommonUtils;
import org.jboss.pnc.reqour.common.GitCommands;
import org.jboss.pnc.reqour.common.exceptions.GitException;
import org.jboss.pnc.reqour.common.executor.process.ProcessExecutor;
import org.jboss.pnc.reqour.common.utils.GitUtils;
import org.jboss.pnc.reqour.common.utils.IOUtils;
import org.jboss.pnc.reqour.model.ProcessContext;
import org.jboss.pnc.reqour.model.RemoteRefs;
import org.jboss.pnc.reqour.runtime.UserLogger;
import org.slf4j.Logger;

import lombok.extern.slf4j.Slf4j;

/**
 * Service for pushing alignment changes once the manipulation took place.
 */
@ApplicationScoped
@Slf4j
public class AdjustmentPusherImpl implements AdjustmentPusher {

    @Inject
    ProcessExecutor processExecutor;

    @Inject
    GitCommands gitCommands;

    @Inject
    NarrowTagFetcher narrowTagFetcher;

    @Inject
    @UserLogger
    Logger userLogger;

    private final Path workdir = CommonUtils.getAdjustDir();

    @Override
    public AdjustmentPushResult pushAlignedChanges(
            AdjustRequest adjustRequest,
            ManipulatorResult manipulatorResult,
            boolean noAlignmentChangesAllowed) {
        userLogger.info("Pushing aligned changes");
        String executionRootVersion = manipulatorResult.getVersioningState() == null ? null
                : manipulatorResult.getVersioningState().getExecutionRootVersion();

        // With narrow tag fetch only the tags pointing at HEAD were fetched while cloning. Take a fresh snapshot of the
        // remote and fetch the tags named after the aligned version, which are the candidates for tag re-use.
        // Name collisions and branch existence are then checked against the snapshot instead of local refs.
        final RemoteRefs remoteRefs;
        if (narrowTagFetcher.isEnabled()) {
            remoteRefs = narrowTagFetcher.snapshot(workdir);
            Set<String> candidates = remoteRefs.tagsNamedAfter(executionRootVersion);
            userLogger.info(
                    "Narrow tag fetch: {} candidate tag(s) named after '{}': {}",
                    candidates.size(),
                    executionRootVersion,
                    candidates);
            narrowTagFetcher.fetchMissingTags(workdir, candidates);
        } else {
            remoteRefs = null;
        }

        prepareSearchingBranch(workdir);
        String tagName = findTag(workdir);
        if (tagName == null) {
            log.debug("No existing commit/tag with changes to commit is present. Creating new commit/tag");
            tagName = createTag(
                    workdir,
                    executionRootVersion,
                    getTagMessage(adjustRequest.getRef(), adjustRequest.getBuildType()),
                    noAlignmentChangesAllowed,
                    remoteRefs);
        }
        userLogger.info("Tag name is '{}'", tagName);

        pushTag(workdir, tagName);
        String taggedCommitId = getCommitOfTag(workdir, tagName);
        createBranchForTaggedCommit(workdir, tagName, taggedCommitId, remoteRefs);

        return new AdjustmentPushResult(taggedCommitId, tagName);
    }

    private void prepareSearchingBranch(Path workdir) {
        ProcessContext.Builder processContextBuilder = ProcessContext
                .withWorkdirAndConsumers(workdir, userLogger::info, userLogger::warn);

        gitCommands.createBranch("reqour_search_temp_branch_" + UUID.randomUUID(), processContextBuilder);
        gitCommands.addAll(processContextBuilder);
    }

    private String findTag(Path workdir) {
        ProcessContext.Builder processContextBuilder = ProcessContext
                .withWorkdirAndConsumers(workdir, userLogger::info, userLogger::warn);

        String currentTreeSha = gitCommands.writeTree(processContextBuilder);
        log.debug("Current tree SHA is: {}", currentTreeSha);
        return findTagByTreeSha(workdir, currentTreeSha);
    }

    /**
     * Try to find the tag corresponding to the provided tree SHA
     */
    String findTagByTreeSha(Path workdir, String treeSha) {
        ProcessContext.Builder processContextBuilder = ProcessContext
                .withWorkdirAndConsumers(workdir, userLogger::info, userLogger::warn);
        List<String> tags = IOUtils.splitByNewLine(
                processExecutor.stdout(
                        processContextBuilder.command(
                                List.of("git", "--no-pager", "log", "--pretty=%T::%d", "--tags", "--no-walk"))));

        Optional<String> treeReferences = tags.stream()
                .filter(entry -> entry.startsWith(treeSha))
                .findFirst()
                .map(entry -> entry.split("::")[1].strip());
        if (treeReferences.isEmpty()) {
            return null;
        }

        Pattern p = Pattern.compile("^\\(.*?tag: ([^,)]+).*\\)$");
        Matcher m = p.matcher(treeReferences.get());
        if (m.matches()) {
            String tagName = m.group(1);
            log.debug("The tag with tree SHA {} was found: '{}'", treeSha, tagName);
            return tagName;
        }

        log.debug("No tag with the tree SHA {} was found", treeSha);
        return null;
    }

    private void pushTag(Path workdir, String tagName) {
        ProcessContext.Builder processContextBuilder = ProcessContext
                .withWorkdirAndConsumers(workdir, userLogger::info, userLogger::warn);
        gitCommands.pushTags(GitUtils.DEFAULT_REMOTE_NAME, List.of(tagName), processContextBuilder);
    }

    private String createTag(
            Path workdir,
            String alignmentRootVersion,
            String tagMessage,
            boolean noAlignmentChangesAllowed,
            RemoteRefs remoteRefs) {
        ProcessContext.Builder processContextBuilder = ProcessContext
                .withWorkdirAndConsumers(workdir, userLogger::info, userLogger::warn);

        String commitId = tryCommitChanges(processContextBuilder, noAlignmentChangesAllowed);

        log.debug("Going to create a new tag for commit: {}", commitId);
        String tagName = computeTagName(processContextBuilder, alignmentRootVersion, commitId, remoteRefs);
        log.debug("The commit is going to be tagged as '{}'", tagName);

        tryTagHead(processContextBuilder, tagName, tagMessage, noAlignmentChangesAllowed);
        return tagName;
    }

    private String tryCommitChanges(ProcessContext.Builder processContextBuilder, boolean noAlignmentChangesAllowed) {
        try {
            return commitChanges(processContextBuilder);
        } catch (GitException ex) {
            if (!noAlignmentChangesAllowed) {
                // in case no alignment changes are a problem, we (intentionally) re-throw the exception
                throw ex;
            }
            log.warn("Reqour failed to commit, but was set not to fail on no alignment changes");
            // no changes were made, so the current HEAD is the right commit SHA
            return gitCommands.revParse(workdir);
        }
    }

    private String commitChanges(ProcessContext.Builder processContextBuilder) {
        log.debug("Committing changes done by Reqour");
        gitCommands.commit("Reqour", processContextBuilder);
        return gitCommands.revParse(workdir);
    }

    private String computeTagName(
            ProcessContext.Builder processContextBuilder,
            String alignmentRootVersion,
            String commitId,
            RemoteRefs remoteRefs) {
        String tagName = (alignmentRootVersion != null) ? alignmentRootVersion : String.format("reqour-%s", commitId);
        if (isTagTaken(tagName, processContextBuilder, remoteRefs)) {
            String adjustedTagName = adjustTagName(tagName, commitId);
            if (remoteRefs != null) {
                ensureRemoteTagCanBeUsedFor(adjustedTagName, commitId, remoteRefs, processContextBuilder);
            }
            return adjustedTagName;
        }
        return tagName;
    }

    /**
     * A tag name is taken if the tag exists locally or, with narrow tag fetch (non-null {@code remoteRefs}), at the
     * remote, because not every remote tag has been fetched.
     */
    private boolean isTagTaken(
            String tagName,
            ProcessContext.Builder processContextBuilder,
            RemoteRefs remoteRefs) {
        return gitCommands.doesTagExistLocally(tagName, processContextBuilder)
                || (remoteRefs != null && remoteRefs.hasTag(tagName));
    }

    /**
     * With narrow tag fetch, the adjusted tag name {@code <name>-<sha8>} may exist at the remote without being fetched.
     * If it points at the commit being tagged, fetch it so that it is re-used (and the push is a no-op); if it points
     * at another commit, fail clearly instead of failing on the push of a clashing tag.
     */
    private void ensureRemoteTagCanBeUsedFor(
            String tagName,
            String commitId,
            RemoteRefs remoteRefs,
            ProcessContext.Builder processContextBuilder) {
        Optional<String> remoteCommit = remoteRefs.commitOfTag(tagName);
        if (remoteCommit.isEmpty() || gitCommands.doesTagExistLocally(tagName, processContextBuilder)) {
            return;
        }
        if (!remoteCommit.get().equals(commitId)) {
            throw new GitException(
                    String.format(
                            "Tag '%s' already exists in the downstream repository and points at commit %s, not at %s",
                            tagName,
                            remoteCommit.get(),
                            commitId));
        }
        narrowTagFetcher.fetchMissingTags(workdir, Set.of(tagName));
    }

    private void tryTagHead(
            ProcessContext.Builder processContextBuilder,
            String tagName,
            String tagMessage,
            boolean failOnNoAlignmentChanges) {
        try {
            tagHead(processContextBuilder, tagName, tagMessage);
        } catch (GitException ex) {
            if (failOnNoAlignmentChanges) {
                // in case no alignment changes do matter, we (intentionally) re-throw the exception
                throw ex;
            }
            log.warn("Reqour failed to create a new tag, but was set not to fail on no alignment changes");
        }
    }

    private void tagHead(ProcessContext.Builder processContextBuilder, String tagName, String tagMessage) {
        if (!gitCommands.doesTagExistLocally(tagName, processContextBuilder)) {
            gitCommands.createAnnotatedTag(tagName, tagMessage, processContextBuilder);
        }
    }

    private String getCommitOfTag(Path workdir, String tagName) {
        ProcessContext.Builder processContextBuilder = ProcessContext
                .withWorkdirAndConsumers(workdir, userLogger::info, userLogger::warn);
        return gitCommands.getCommitByTag(tagName, processContextBuilder);
    }

    private static String adjustTagName(String tagName, String commitId) {
        return String.format("%s-%s", tagName, commitId.substring(0, 8));
    }

    private void createBranchForTaggedCommit(Path workdir, String tagName, String commitId, RemoteRefs remoteRefs) {
        ProcessContext.Builder processContextBuilder = ProcessContext
                .withWorkdirAndConsumers(workdir, userLogger::info, userLogger::warn);
        String branchName = "branch-reqour-" + tagName + "-" + commitId;

        // with narrow tag fetch, the remote-tracking branches are not fetched, so ask the remote snapshot instead
        boolean doesBranchAlreadyExist = remoteRefs != null ? remoteRefs.hasBranch(branchName)
                : gitCommands.doesBranchExistAtRemote(branchName, processContextBuilder);
        if (doesBranchAlreadyExist) {
            userLogger.debug("Branch '{}' already exists, skipping the creation", branchName);
            // In case the branch already exists, nothing to do (we're assuming that this means the commit is already in
            // the branch)
            return;
        }

        userLogger.debug("Creating branch '{}'", branchName);
        gitCommands.createBranch(branchName, processContextBuilder);
        gitCommands.push(branchName, false, processContextBuilder);
    }

    private String getTagMessage(String originalReference, BuildType adjustType) {
        return String.format(
                "Tag automatically generated from Reqour\n" + "Original Reference: %s\n" + "Adjust Type: %s",
                originalReference,
                adjustType);
    }
}
