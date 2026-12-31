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

#### Scenario: A necessary hook does not fit
- **WHEN** a hook without `lose` does not fit a new release of Flow, or the build of it fails
- **THEN** nothing is published and one issue names the run

#### Scenario: A hook of a comfort feature does not fit
- **WHEN** a hook with `lose` does not fit
- **THEN** the pre-release comes out and its notes have the text of `lose`

### Requirement: The changes name code, not lines
The changes to Flow SHALL be build settings, steps by a pattern of names and hooks that name a function and a
statement. There SHALL be no line patch.

#### Scenario: Flow adds lines
- **WHEN** a new release has other lines beside the place of a hook
- **THEN** the hook fits without a change

### Requirement: No logo of Flow
The app SHALL show no icon and no logo of Flow.

#### Scenario: A new icon
- **WHEN** a new release of Flow has one more launcher icon
- **THEN** that name shows the picture of Rulla

### Requirement: One launcher entry
The app SHALL have one launcher entry. An update SHALL keep it.

#### Scenario: Update
- **WHEN** an installed earlier version is updated
- **THEN** the launcher shows one icon of Rulla

### Requirement: A stop only for harm
A step by pattern SHALL stop the build only if the app would have a second launcher entry or none, the sign-in of
Flow, or a picture with the logo of Flow. A check of the build SHALL stop it if a backup would hold our secrets.

#### Scenario: Flow moves something that the app does not need
- **WHEN** a step does not find such a thing
- **THEN** the build goes on and the report has a note
