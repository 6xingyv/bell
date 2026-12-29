# Bell versioning

`gradle.properties` is the source of truth for the public version:

- `bellVersionName` is the `major.minor.patch` version used by Android and desktop builds.
- `bellVersionCode` is Android's positive, monotonically increasing integer. Increase it for every public release; never reuse or decrease a published code.

For a release, update both values manually in the same commit and push a matching `v<bellVersionName>` tag. Android, Desktop, and CI use the declared version without adding a suffix. The release workflow checks the tag name and that the version code is greater than the previous release; CI records the commit separately in the package metadata.

The build workflow stores the resolved version name, version code, and source commit in `bell-version.properties` alongside its artifacts. The release workflow checks this metadata against the tagged source before publishing, including when it downloads artifacts from a manually selected run.
