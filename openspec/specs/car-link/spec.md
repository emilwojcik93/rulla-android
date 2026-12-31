# Car link

## Purpose
The phone sends film and sound to the car app (protocol: docs/PROTOCOL.md).

## Requirements

### Requirement: The person allows each car
The app SHALL accept a car only after the person allowed it, and SHALL NOT accept a connection on mobile data.

#### Scenario: New car
- **WHEN** a car with an unknown token connects
- **THEN** the phone asks "Allow the car?" and sends no picture before the answer

### Requirement: Off at first
"Car link" and "Use while driving" SHALL be off until the person sets them.

#### Scenario: First start
- **WHEN** the person installs the app
- **THEN** the phone waits for no car

### Requirement: A lost car does not play on the phone speaker
The app SHALL pause the film 10 s after the car is gone.

#### Scenario: Car returns
- **WHEN** the car returns within 5 minutes and the person did not play or pause the film
- **THEN** the film plays again

### Requirement: The log holds no names
The log and METRICS SHALL hold only fixed words and numbers.

#### Scenario: A film plays
- **WHEN** a film goes to the car
- **THEN** the log holds no title, id, address or token

### Requirement: English only
The app SHALL hold English texts only.

#### Scenario: A phone in another language
- **WHEN** the phone has another language
- **THEN** the app shows English

### Requirement: English numbers and dates
The app SHALL format numbers and dates in English and SHALL keep the country and the subtitle language of the phone.

#### Scenario: A phone in another language
- **WHEN** the phone has another language
- **THEN** a number of views reads as in English
