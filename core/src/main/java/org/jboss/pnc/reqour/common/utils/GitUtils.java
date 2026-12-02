/*
 * SPDX-FileCopyrightText: Copyright © 2024 Red Hat, Inc.
 * SPDX-License-Identifier: Apache-2.0
 */
package org.jboss.pnc.reqour.common.utils;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.jboss.pnc.reqour.common.exceptions.GitException;
import org.jboss.pnc.reqour.model.ProcessContext;

/**
 * Utility class, which composes the full git commands. <br/>
 * <br/>
 * Note: These commands are often further used as {@link ProcessContext#getCommand()}. That's the reason why it is
 * returning {@code List<String>} (instead of {@code String}).
 */
public class GitUtils {

    public static final String DEFAULT_REMOTE_NAME = "origin";
    public static final String FETCH_HEAD = "FETCH_HEAD";

    public static List<String> add(String filename, boolean force) {
        List<String> command = new ArrayList<>(List.of("git", "add"));
        if (force) {
            command.add("--force");
        }
        command.add("--");
        command.add(filename);

        return command;
    }

    public static List<String> addAll() {
        return List.of("git", "add", "--all");
    }

    public static List<String> branch() {
        return List.of("git", "branch", "-a");
    }

    public static List<String> checkout(String ref, boolean force) {
        List<String> command = new ArrayList<>(List.of("git", "checkout"));
        if (force) {
            command.add("--force");
        }
        command.add(ref);

        return command;
    }

    public static List<String> clone(String url) {
        return List.of("git", "clone", url, ".");
    }

    /**
     * We clone to the .git folder, based on this stackoverflow answer:
     * https://stackoverflow.com/questions/67699/how-do-i-clone-all-remote-branches/7216269#7216269
     * However, the current dir containing the .git folder will be a git repository
     *
     * @param url git url to clone to
     * @return
     */
    public static List<String> cloneMirror(String url) {
        return List.of("git", "clone", "--mirror", url, "./.git");
    }

    public static List<String> commit(String commitMessage) {
        return List.of("git", "commit", "-m", commitMessage);
    }

    public static List<String> configureUserEmail(String email) {
        return List.of("git", "config", "--local", "user.email", email);
    }

    public static List<String> configureUserName(String username) {
        return List.of("git", "config", "--local", "user.name", username);
    }

    public static List<String> disableBareRepository() {
        return List.of("git", "config", "--bool", "core.bare", "false");
    }

    public static List<String> init(boolean bare) {
        List<String> command = new ArrayList<>(List.of("git", "init"));
        if (bare) {
            command.add("--bare");
        }

        return command;
    }

    public static List<String> doesBranchExistLocally(String ref) {
        return List.of("git", "show-ref", "-q", "--heads", ref);
    }

    public static List<String> doesBranchExistAtRemote(String remote, String branch) {
        return List.of("git", "show-branch", String.format("remotes/%s/%s", remote, branch));
    }

    public static List<String> doesTagExistLocally(String ref) {
        return List.of("git", "show-ref", "-q", "--tags", ref);
    }

    public static List<String> doesTagExistAtRemote(String remote, String tag) {
        return List.of("git", "ls-remote", "--exit-code", remote, String.format("refs/tags/%s", tag));
    }

    public static List<String> doesShaExists(String ref) {
        return List.of("git", "cat-file", "-e", ref + "^{commit}");
    }

    public static List<String> lfsInstall() {
        return List.of("git", "lfs", "install");
    }

    public static List<String> lfsFetchAll() {
        return List.of("git", "lfs", "fetch", "--all");
    }

    public static List<String> fetchRef(String remote, String ref, boolean fetchShallowly, boolean dryRun) {
        List<String> command = new ArrayList<>(List.of("git", "fetch", remote, ref));
        if (fetchShallowly) {
            command.add("--depth=1");
        }
        if (dryRun) {
            command.add("--dry-run");
        }
        return command;
    }

    public static List<String> push(String remote, String ref, boolean force) {
        List<String> command = new ArrayList<>(List.of("git", "push"));
        if (force) {
            command.add("--force");
        }
        command.add(remote);
        command.add(ref);

        return command;
    }

    public static List<String> pushAll(String remote) {
        return List.of("git", "push", "--all", remote);
    }

    public static List<String> pushTags(String remote, List<String> tags) {
        if (tags.isEmpty()) {
            throw new GitException("Cannot push tags to " + remote + ", since tags is an empty array.");
        }

        var command = new ArrayList<>(List.of("git", "push", remote, "tag"));
        command.addAll(tags);
        return command;
    }

    public static List<String> pushAllTags(String remote) {
        return List.of("git", "push", "--tags", remote);
    }

    public static List<String> pushRefWithTags(String ref, String remote, List<String> tags) {
        if (tags.isEmpty()) {
            throw new GitException("Cannot push tags to " + remote + ", since tags is an empty array.");
        }

        var command = new ArrayList<>(List.of("git", "push", remote, ref, "tag"));
        command.addAll(tags);
        return command;
    }

    public static List<String> addRemote(String remote, String url) {
        return List.of("git", "remote", "add", remote, url);
    }

    public static List<String> renameRemote(String oldRemote, String newRemote) {
        return List.of("git", "remote", "rename", oldRemote, newRemote);
    }

    public static List<String> revParse(String ref) {
        return List.of("git", "rev-parse", ref);
    }

    public static List<String> remove(String filename, boolean cached) {
        List<String> command = new ArrayList<>(List.of("git", "rm"));
        if (cached) {
            command.add("--cached");
        }
        command.add("--");
        command.add(filename);

        return command;
    }

    public static List<String> submoduleUpdateInit() {
        // Rewrite the unauthenticated git://github.com/ protocol to https://github.com/ for the (recursive) submodule
        // clones. GitHub permanently disabled the git:// protocol in 2022 (and it is commonly blocked by firewalls), so
        // submodules declaring such URLs (e.g. okhttp's hpack-test-case) would otherwise hang and time out. This has to
        // be passed as '-c' on the command (rather than 'git config'), because the surrounding repository's local
        // config is not read by the fresh 'git clone' subprocess spawned per submodule; '-c' propagates to it via
        // GIT_CONFIG_PARAMETERS.
        return List.of(
                "git",
                "-c",
                "url.https://github.com/.insteadOf=git://github.com/",
                "submodule",
                "update",
                "--init");
    }

    public static List<String> createBranch(String branchName) {
        return List.of("git", "switch", "-c", branchName);
    }

    public static List<String> listTags() {
        return List.of("git", "tag");
    }

    public static List<String> listTagsReachableFromReference(String ref) {
        return List.of("git", "tag", "--merged", ref);
    }

    public static List<String> createAnnotatedTag(String name, String message) {
        return List.of("git", "tag", "-a", "-m", message, name);
    }

    public static List<String> createLightweightTag(String name) {
        return List.of("git", "tag", name);
    }

    public static List<String> fetchTags(String remote, boolean shallow) {
        List<String> command = new ArrayList<>(List.of("git", "fetch", remote, "--tags"));
        if (shallow) {
            command.add("--depth=1");
        }
        return command;
    }

    /**
     * List the tags and branches of the remote (names and SHAs only, no objects are downloaded).
     */
    public static List<String> lsRemoteTagsAndHeads(String remote) {
        return List.of("git", "ls-remote", "--tags", "--heads", remote);
    }

    /**
     * Fetch exactly the given tags from the remote. <br/>
     * <br/>
     * Explicit refspecs together with {@code --no-tags} make sure that neither the remote's default
     * {@code refs/heads/*} refspec nor tag auto-following brings in any other ref. The refspecs are not forced
     * ({@code +}), so an existing local tag is never overwritten.
     *
     * @param remote remote to fetch from
     * @param tags tag names (without {@code refs/tags/})
     * @param shallow whether to fetch with {@code --depth=1}; must be {@code false} in a full clone, otherwise the
     *        clone is converted into a shallow one
     */
    public static List<String> fetchTagRefs(String remote, Collection<String> tags, boolean shallow) {
        List<String> command = new ArrayList<>(List.of("git", "fetch", "--no-tags"));
        if (shallow) {
            command.add("--depth=1");
        }
        command.add(remote);
        for (String tag : tags) {
            command.add(String.format("refs/tags/%1$s:refs/tags/%1$s", tag));
        }
        return command;
    }

    public static List<String> getCommitByTag(String tagName) {
        return List.of("git", "rev-list", "-n", "1", tagName);
    }

    public static List<String> version() {
        return List.of("git", "--version");
    }

    public static List<String> writeTree() {
        return List.of("git", "write-tree");
    }

    public static List<String> resetHard() {
        return List.of("git", "reset", "--hard");
    }
}
