# Bell versioning

`gradle.properties` is the source of truth for the public version:

- `bellVersionName` is the `major.minor.patch` version used by Android and desktop builds.
- `bellVersionCode` is Android's positive, monotonically increasing integer. Increase it for every public release; never reuse or decrease a published code.

For a release, update both values in the same commit and push a matching `v<bellVersionName>` tag. The release workflow rejects a tag whose name does not match the configured version, and it checks that the version code is greater than the previous release. CI builds keep the configured code and add `-ci.<12-character-commit-sha>` to the version name. They do not consume version codes based on GitHub run numbers.

The build workflow stores the resolved version name, version code, and source commit in `bell-version.properties` alongside its artifacts. The release workflow checks this metadata against the tagged source before publishing, including when it downloads artifacts from a manually selected run.
