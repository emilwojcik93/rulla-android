# YouTube account

## Purpose
An optional sign-in with a code.

## Requirements

### Requirement: Optional, and no password in the app
The app SHALL work without an account and SHALL sign in only with a code that the person confirms in a browser.

#### Scenario: Sign-in
- **WHEN** the person taps "Sign in with a code"
- **THEN** the app shows a code and opens no password field

### Requirement: The token stays on the phone
The app SHALL encrypt the token with a key of the Android Keystore in a folder that Android does not back up, and
SHALL send it only to Google and YouTube.

#### Scenario: Sign-out
- **WHEN** the person signs out
- **THEN** the app deletes the token and asks Google to cancel it
