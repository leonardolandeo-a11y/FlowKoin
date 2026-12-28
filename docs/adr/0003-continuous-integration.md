# ADR 0003: Continuous integration

- **Status:** accepted
- **Date:** 2026-12-27

## Context

Tests only ran on the developer's computer, so nothing proved that `main` builds elsewhere. The repository is public.

## Decisions

### 1. One job on GitHub Actions

`.github/workflows/ci.yml` runs `./mvnw verify` for pull requests and for `main`, so the packaged JAR is the code that
was tested. Testcontainers starts PostgreSQL, as it does locally.

- *Rejected:* a PostgreSQL service container, which would be a second definition of the same database.
- *Rejected:* separate unit and integration jobs. They repeat the setup to save a few seconds.
- *Rejected:* parallel test JVMs. With 4 CPUs they took 58 s instead of 43 s.

### 2. Migrations cannot change once merged

A pull request fails if it edits, renames or deletes an existing migration. The tests cannot notice this, because they
start from an empty database, while Flyway would reject the new checksum on every existing one.

### 3. Least privilege

- The workflow token can only read the code, and no secrets are used.
- *Rejected:* `pull_request_target`, which gives code from forks a privileged context.
- Actions come only from GitHub and are pinned to a commit, because a tag can be moved. The Maven Wrapper verifies the
  SHA-256 of the Maven distribution, and Maven rejects artifacts with a wrong checksum.
- Test and coverage reports are artifacts. *Rejected:* external report services, which need a token or write access.

### 4. Coverage is reported, not enforced

JaCoCo measured 96.5% of lines and 86.6% of branches when it was added. A threshold would reward tests written for the
number; review the uncovered branches first.

### 5. Security scanning by GitHub

Dependabot, secret scanning with push protection, and CodeQL's default setup are configured in the repository settings.
*Rejected:* OWASP dependency-check, which needs an API key and a large download for similar results.

## Consequences

- Logs and reports are public: tests must never use real data.
- Migrations are tested on empty databases, not on existing rows.
- Docker Hub or Maven Central being unavailable fails the build.
- CodeQL's default setup does not analyse generated code, such as Lombok getters.
- The PostgreSQL image in the tests is not tracked by Dependabot; upgrade it together with `compose.yaml`.
- Renaming the job `Build and test` requires changing the required check in the ruleset of `main`.
