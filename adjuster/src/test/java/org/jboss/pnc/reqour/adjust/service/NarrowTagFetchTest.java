/*
 * SPDX-FileCopyrightText: Copyright © 2024 Red Hat, Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package org.jboss.pnc.reqour.adjust.service;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import jakarta.inject.Inject;

import org.apache.commons.io.FileUtils;
import org.jboss.pnc.api.enums.BuildType;
import org.jboss.pnc.api.reqour.dto.AdjustRequest;
import org.jboss.pnc.api.reqour.dto.InternalGitRepositoryUrl;
import org.jboss.pnc.api.reqour.dto.ManipulatorResult;
import org.jboss.pnc.api.reqour.dto.VersioningState;
import org.jboss.pnc.reqour.adjust.model.AdjustmentPushResult;
import org.jboss.pnc.reqour.adjust.profile.WithNarrowTagFetch;
import org.jboss.pnc.reqour.common.utils.IOUtils;
import org.jboss.pnc.reqour.service.scmcreation.GitLabApiService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import io.quarkus.test.InjectMock;
import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/**
 * End-to-end tests of the narrow tag fetch against a real (bare, {@code file://}) downstream repository: clone with
 * {@link RepositoryFetcherImpl}, then push with {@link AdjustmentPusherImpl}, both working in the adjust directory.
 */
@QuarkusTest
@TestProfile(WithNarrowTagFetch.class)
class NarrowTagFetchTest {

    private static final Path ADJUST_DIR = Path.of("/tmp/adjust");
    private static final String POM = "pom.xml";
    private static final String BASE_VERSION = "1.0";
    private static final String ALIGNED_VERSION = "1.0.rhlw-00001";

    @Inject
    RepositoryFetcherImpl repositoryFetcher;

    @Inject
    AdjustmentPusherImpl adjustmentPusher;

    @InjectMock
    GitLabApiService gitlabApiService;

    private Path root;
    private Path remote;
    private Path seed;
    private String mainCommit;

    @BeforeEach
    void setUp() throws Exception {
        Mockito.when(gitlabApiService.doesTagProtectionAlreadyExist(Mockito.any())).thenReturn(true);
        FileUtils.deleteDirectory(ADJUST_DIR.toFile());
        Files.createDirectory(ADJUST_DIR);

        root = IOUtils.createTempDir("narrow-tag-fetch-", "narrow tag fetch test repositories");
        remote = root.resolve("remote.git");
        seed = root.resolve("seed");
        Files.createDirectories(remote);
        Files.createDirectories(seed);
        git(remote, "init", "-q", "--bare");

        git(seed, "init", "-q", "-b", "main");
        git(seed, "config", "user.email", "test@test");
        git(seed, "config", "user.name", "test");
        git(seed, "remote", "add", "origin", remote.toUri().toString());
        writePom(seed, BASE_VERSION);
        git(seed, "add", "-A");
        git(seed, "commit", "-q", "-m", "initial");
        mainCommit = git(seed, "rev-parse", "HEAD");
        // tags pointing at the commit that is going to be checked out
        git(seed, "tag", "-a", "-m", "upstream release", BASE_VERSION);
        git(seed, "tag", "v" + BASE_VERSION);

        // unrelated refs which narrow tag fetch must not download
        git(seed, "switch", "-q", "-c", "unrelated");
        Files.writeString(seed.resolve("unrelated.txt"), "unrelated\n");
        git(seed, "add", "-A");
        git(seed, "commit", "-q", "-m", "unrelated");
        for (int i = 0; i < 5; i++) {
            git(seed, "tag", "unrelated-" + i);
        }
        git(seed, "branch", "branch-reqour-unrelated");
        git(seed, "switch", "-q", "main");

        git(seed, "push", "-q", "origin", "--all");
        git(seed, "push", "-q", "origin", "--tags");
    }

    @AfterEach
    void tearDown() throws IOException {
        FileUtils.deleteDirectory(root.toFile());
        FileUtils.deleteDirectory(ADJUST_DIR.toFile());
        Files.createDirectory(ADJUST_DIR); // other tests expect the adjust directory to exist
    }

    @Test
    void cloneRepository_narrowTagFetch_fetchesOnlyTagsPointingAtHeadAndNoBranches() throws Exception {
        repositoryFetcher.cloneRepository(adjustRequest(), ADJUST_DIR);

        assertThat(lines(git(ADJUST_DIR, "tag"))).containsExactlyInAnyOrder(BASE_VERSION, "v" + BASE_VERSION);
        // origin/main comes from fetching the requested ref itself; no other branch may be fetched
        assertThat(lines(git(ADJUST_DIR, "branch", "-r", "--format=%(refname:short)")))
                .containsOnly("origin/main");
        assertThat(git(ADJUST_DIR, "rev-parse", "HEAD")).isEqualTo(mainCommit);
    }

    @Test
    void pushAlignedChanges_noAlignmentChanges_reusesTagPointingAtHead() throws Exception {
        // the case which would fail if the tags pointing at HEAD were not fetched: nothing to commit, and the
        // version tag already exists at the remote
        repositoryFetcher.cloneRepository(adjustRequest(), ADJUST_DIR);

        AdjustmentPushResult result = adjustmentPusher
                .pushAlignedChanges(adjustRequest(), manipulatorResult(BASE_VERSION), false);

        assertThat(result.commit()).isEqualTo(mainCommit);
        assertThat(result.tag()).isIn(BASE_VERSION, "v" + BASE_VERSION);
    }

    @Test
    void pushAlignedChanges_identicalTreeTaggedAtRemote_reusesCandidateTag() throws Exception {
        String alignedCommit = pushAlignedCommitToRemote(ALIGNED_VERSION, ALIGNED_VERSION);
        repositoryFetcher.cloneRepository(adjustRequest(), ADJUST_DIR);
        assertThat(lines(git(ADJUST_DIR, "tag"))).doesNotContain(ALIGNED_VERSION);
        writePom(ADJUST_DIR, ALIGNED_VERSION); // same change, hence same tree

        AdjustmentPushResult result = adjustmentPusher
                .pushAlignedChanges(adjustRequest(), manipulatorResult(ALIGNED_VERSION), false);

        assertThat(result).isEqualTo(new AdjustmentPushResult(alignedCommit, ALIGNED_VERSION));
        assertThat(remoteBranches()).contains("branch-reqour-" + ALIGNED_VERSION + "-" + alignedCommit);
    }

    @Test
    void pushAlignedChanges_versionTagTakenWithDifferentContent_createsSuffixedTagAndBranch() throws Exception {
        String otherCommit = pushAlignedCommitToRemote(ALIGNED_VERSION, ALIGNED_VERSION + "-other-content");
        repositoryFetcher.cloneRepository(adjustRequest(), ADJUST_DIR);
        writePom(ADJUST_DIR, ALIGNED_VERSION);

        AdjustmentPushResult result = adjustmentPusher
                .pushAlignedChanges(adjustRequest(), manipulatorResult(ALIGNED_VERSION), false);

        assertThat(result.commit()).isNotEqualTo(otherCommit).isNotEqualTo(mainCommit);
        assertThat(result.tag()).isEqualTo(ALIGNED_VERSION + "-" + result.commit().substring(0, 8));
        assertThat(git(remote, "rev-parse", result.tag() + "^{commit}")).isEqualTo(result.commit());
        assertThat(git(remote, "rev-parse", ALIGNED_VERSION + "^{commit}")).isEqualTo(otherCommit);
        assertThat(remoteBranches()).contains("branch-reqour-" + result.tag() + "-" + result.commit());
    }

    @Test
    void pushAlignedChanges_sameAlignmentTwice_secondRunReusesTagAndBranch() throws Exception {
        repositoryFetcher.cloneRepository(adjustRequest(), ADJUST_DIR);
        writePom(ADJUST_DIR, ALIGNED_VERSION);
        AdjustmentPushResult first = adjustmentPusher
                .pushAlignedChanges(adjustRequest(), manipulatorResult(ALIGNED_VERSION), false);

        FileUtils.deleteDirectory(ADJUST_DIR.toFile());
        Files.createDirectory(ADJUST_DIR);
        repositoryFetcher.cloneRepository(adjustRequest(), ADJUST_DIR);
        writePom(ADJUST_DIR, ALIGNED_VERSION);
        AdjustmentPushResult second = adjustmentPusher
                .pushAlignedChanges(adjustRequest(), manipulatorResult(ALIGNED_VERSION), false);

        assertThat(second).isEqualTo(first);
    }

    /**
     * Push a commit on top of main which sets the pom version to {@code pomVersion}, tagged {@code tag}, without
     * moving any branch (like a previous alignment would have done).
     */
    private String pushAlignedCommitToRemote(String tag, String pomVersion) throws Exception {
        git(seed, "switch", "-q", "--detach", "main");
        writePom(seed, pomVersion);
        git(seed, "commit", "-q", "-am", "Reqour");
        String commit = git(seed, "rev-parse", "HEAD");
        git(seed, "tag", "-a", "-m", "previous alignment", tag);
        git(seed, "push", "-q", "origin", "refs/tags/" + tag);
        git(seed, "switch", "-q", "main");
        return commit;
    }

    private AdjustRequest adjustRequest() {
        return AdjustRequest.builder()
                .internalUrl(InternalGitRepositoryUrl.builder().readwriteUrl(remote.toUri().toString()).build())
                .sync(false)
                .ref("main")
                .buildType(BuildType.MVN)
                .buildConfigParameters(Collections.emptyMap())
                .build();
    }

    private static ManipulatorResult manipulatorResult(String version) {
        return ManipulatorResult.builder()
                .versioningState(VersioningState.builder().executionRootVersion(version).build())
                .build();
    }

    private List<String> remoteBranches() throws Exception {
        return lines(git(remote, "for-each-ref", "--format=%(refname:short)", "refs/heads/"));
    }

    private static void writePom(Path repo, String version) throws IOException {
        Files.writeString(repo.resolve(POM), "<project><version>" + version + "</version></project>\n");
    }

    private static List<String> lines(String output) {
        return output.isEmpty() ? List.of() : List.of(output.split("\n"));
    }

    private static String git(Path workdir, String... args) throws IOException, InterruptedException {
        List<String> command = new ArrayList<>(List.of("git"));
        command.addAll(List.of(args));
        Process process = new ProcessBuilder(command).directory(workdir.toFile()).redirectErrorStream(true).start();
        String output = new String(process.getInputStream().readAllBytes()).strip();
        int exitCode = process.waitFor();
        if (exitCode != 0) {
            throw new IllegalStateException(
                    "git " + String.join(" ", args) + " failed (exit " + exitCode + "):\n" + output);
        }
        return output;
    }
}
