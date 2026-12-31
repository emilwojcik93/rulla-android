# Logs

## Purpose
Logs that help to find a fault, without data of a person.

## Requirements

### Requirement: One id for each install
The app SHALL make one random id of 4 characters (0-9, A-F) and keep it. It SHALL show it on the page about the app,
write it in the first line of each run and send it to the car as `phone_id`.

#### Scenario: Second start
- **WHEN** the app starts again
- **THEN** the id is the same and the run number is one more

### Requirement: Log server, off at first
The app SHALL send its log to a server only if the person switched it on and entered address and token.

#### Scenario: No network
- **WHEN** the network is away and comes back
- **THEN** the lines that waited arrive once

#### Scenario: Wrong token
- **WHEN** the server refuses the token
- **THEN** the app says so and tries no more until the settings change

### Requirement: Nothing personal
What the app sends SHALL hold no token, address, title or account name.

#### Scenario: Crash
- **WHEN** the app closes because of an error
- **THEN** the trace that is sent holds class names and lines, and no message

### Requirement: Detailed log
With "Detailed log" on, the app SHALL write one line of numbers each second while pictures go to the car, and SHALL
send `log_detail=1` to the car.

#### Scenario: Off at first
- **WHEN** the app is new
- **THEN** SETTINGS holds `log_detail=0`

### Requirement: A token is for one server
The app SHALL delete the token when the person changes the server address.

#### Scenario: Another address
- **WHEN** the person enters another address
- **THEN** the token is deleted before the address is stored
