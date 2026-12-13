# Repository notes

GitLike is an Android GitHub client written in Java with **no third-party
runtime dependencies**. Keep it that way: use framework widgets (not AndroidX or
Material), `java.net.HttpURLConnection` for HTTP, and the bundled `org.json`
classes for JSON.

## Build

```bash
export ANDROID_HOME=/path/to/android-sdk
./gradlew :app:assembleDebug
./gradlew :app:lintDebug
```

Requires JDK 17+ and Android SDK 34. `local.properties` (ignored) holds
`sdk.dir`.

## Design

- Git operations are implemented over GitHub's Git Data REST API, not a local
  git binary. See `data/RepoManager.java`.
- `commit` creates blob/tree/commit objects but does not move the branch;
  `push` fast-forwards the branch ref with `PATCH /git/refs/heads/{branch}`.
  This is why commit and push are separate actions.
- Per-project metadata (remote coordinates, last synced commit, blob SHAs for
  diffing, staging list) lives in `.gitlike/meta.json` inside each project.
- `.gitlike` is reserved; clone/pull/commit skip it so a repository cannot
  overwrite local metadata.
- Pull compares the git blob SHA-1 of local files with the last synced SHA and
  refuses to overwrite local edits.

## Testing the data layer without a device

`data/` has no Android UI dependencies except `ProjectStore`'s `Context`
constructor. It can be compiled against `platforms/android-34/android.jar` plus
an `org.json` jar and run on the JVM with a small `android.util.Base64` stub.
`RepoManager` is testable with an in-memory `GitHubClient` subclass.
