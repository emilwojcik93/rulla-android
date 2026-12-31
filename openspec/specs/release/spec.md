# Release

## Purpose
How people get and update the app.

## Requirements

### Requirement: The version name is the version
`versionName` SHALL be equal to the release tag without "v".

#### Scenario: Obtainium
- **WHEN** the tag `v<version>` is released
- **THEN** the installed app reports `<version>`

### Requirement: One signed APK
Each release SHALL hold one arm64 APK and its SHA-256, signed with the certificate in ci/cert.sha256.

#### Scenario: Wrong key
- **WHEN** the certificate of the built APK differs
- **THEN** the workflow publishes nothing

### Requirement: No update of the original app
The app SHALL NOT offer an update of Flow.

#### Scenario: Start
- **WHEN** the app starts
- **THEN** it asks Flow for no release

### Requirement: A new release of Flow becomes a pre-release
A daily workflow SHALL build each new stable release of Flow and publish it as a pre-release, or open one issue.

#### Scenario: A patch does not fit
- **WHEN** the build of a new release of Flow fails
- **THEN** nothing is published and one issue names the run
