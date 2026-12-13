# GitLike

A small, dependency-free GitHub client for Android. It implements a practical
subset of git on top of the GitHub REST API: create a repository, clone it,
edit files, stage them, commit, pull and push.

The app module has **no third-party runtime dependencies**. Networking uses
`java.net.HttpURLConnection`, JSON uses the `org.json` classes bundled with
Android, and the UI uses only framework widgets. Gradle and the Android Gradle
Plugin are build tools, not app libraries.

## Features

- **Local project list** of every repository you created or cloned.
- **Create repository** on GitHub (name, description, private/public, optional
  README) and clone it locally in one step.
- **Clone / import** an existing repository by `owner/repo` or URL.
- **File explorer dialog** with:
  - folder navigation,
  - create new files and folders,
  - import one or more files from device storage,
  - stage/unstage and delete entries.
- **Built-in text editor** for project files (UTF-8, monospace, binary-safe).
- **Stage, commit, pull, push** actions.
- **Settings** screen to store and verify a GitHub personal access token.

## How git maps to the GitHub REST API

There is no local git binary. The app uses GitHub's [Git Data API](https://docs.github.com/en/rest/git):

| Action  | What the app does |
|---------|-------------------|
| Clone   | `GET /git/ref/heads/{branch}` -> `GET /git/commits/{sha}` -> `GET /git/trees/{tree}?recursive=1` -> download each blob with `GET /git/blobs/{sha}` and write it to local storage. |
| Pull    | Compare the remote tree with the blob SHAs recorded at the last sync. Download changed/new blobs, delete removed files. Local edits that would be overwritten are detected (git blob SHA-1) and abort the pull. |
| Stage   | Record the selected paths in `.gitlike/meta.json` (the staging area). |
| Commit  | `POST /git/blobs` for each staged file, `POST /git/trees` with `base_tree`, then `POST /git/commits`. The branch is **not** moved yet, so a commit can exist locally without being published. |
| Push    | `PATCH /git/refs/heads/{branch}` to fast-forward the branch to the pending commit. A non-fast-forward update is rejected, so pull first. |
| Create  | `POST /user/repos`. If the repository is created without a README, an initial commit and branch are created through the Git Data API. |

A pending commit can be discarded from the project menu if the remote advanced
and the push was rejected.

## Local storage

Each project lives in the app's private files directory:

```
files/projects/<owner>_<repo>/
    files/              working tree
    .gitlike/meta.json  remote info, last synced commit, blob SHAs, staging area
```

## Authentication

Open **Settings**, paste a GitHub personal access token and tap **Test
connection**. A classic token needs the `repo` scope; a fine-grained token needs
contents read/write and repository administration (to create repositories).
The token is stored in the app's private `SharedPreferences`. It is never
logged or written to the repository. For stronger protection on shared devices,
prefer a fine-grained token with the minimum required access and revoke it when
you are done.

## Build

Requirements: JDK 17 or newer, Android SDK Platform 34, Build-Tools 34.0.0.

```bash
# point Gradle at your SDK
echo "sdk.dir=$ANDROID_HOME" > local.properties

./gradlew :app:assembleDebug
# APK: app/build/outputs/apk/debug/app-debug.apk
```

You can also open the project directly in Android Studio.

- `minSdk` 24 (Android 7.0)
- `targetSdk` / `compileSdk` 34

### CI

The `Build APK` workflow (`.github/workflows/build.yml`) runs on pushes to
`main`/`master`, on pull requests, and manually via **Actions > Build APK >
Run workflow**. It builds the debug APK and uploads it as the
`gitlike-debug-apk` artifact, downloadable from the workflow run page.

## Project layout

```
app/src/main/java/com/gitlike/app/
    MainActivity.java        project list, create, clone
    ProjectActivity.java     working tree, stage/commit/pull/push
    EditorActivity.java      text editor
    SettingsActivity.java    token settings
    data/
        GitHubClient.java    REST transport + Git Data API calls
        RepoManager.java     clone/pull/commit/push/stage logic
        ProjectStore.java    on-disk projects and metadata
        ProjectMeta.java     metadata model
        FileEntry.java       file list model
    ui/
        FileExplorerDialog.java
        ProjectAdapter.java
        FileAdapter.java
    util/
        Async.java           background work + UI callbacks
        Prefs.java           private settings
```

## Limitations

- Text files only in the editor; binary files can be imported but not edited.
- No branch switching, merge conflict resolution, tags or history browsing.
- Very large blobs (over GitHub's blob API limits) are not supported.
- Pull refuses to overwrite local edits; resolve them manually, then pull.
