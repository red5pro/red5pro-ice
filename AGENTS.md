# Repository Guidelines

## Project Structure & Module Organization
This repository is a Maven-based Java library (red5pro-ice) derived from ice4j with Mina-based I/O. The main code lives under `src/main/java/com/red5pro/ice`, with major areas such as `harvest`, `nio`, `socket`, `stack`, and `attribute`. Tests are under `src/test/java`, with unit tests alongside integration tests in `src/test/java/com/red5pro/ice/integration`. Test resources are in `src/test/resources`. Documentation and reference material live in `doc/` and `docs/` (RFC notes and compliance analysis).

## Build, Test, and Development Commands
Use Maven for all builds:

```bash
mvn clean install
```
Builds the library; tests are skipped by default.

```bash
mvn clean install -DskipTests=false
```
Builds with unit tests enabled.

```bash
mvn test -DskipTests=false
```
Runs the unit test suite.

```bash
mvn test -DskipTests=false -Dtest=IntegrationTestSuite
```
Runs integration tests against a Docker-based coturn server (Docker required).

```bash
mvn net.revelc.code.formatter:formatter-maven-plugin:format
```
Formats source using `Red5Pro-formatter.xml`.

## Coding Style & Naming Conventions
Java 21, 4-space indentation, LF line endings, and 140-character line width. Follow existing package naming under `com.red5pro.ice`. Use descriptive class names (`*Harvester`, `*Attribute`, `*Test`). Formatting is handled by the Maven formatter plugin; prefer running it before committing.

## Testing Guidelines
Unit tests are JUnit 4 (see `pom.xml` and `src/test/java`). Test classes use the `*Test` or `*Tests` suffix (e.g., `NetworkUtilsTest`, `TransactionSupportTests`). Integration tests live under `com.red5pro.ice.integration` and can skip automatically if Docker is unavailable.

## Branches
- `main` is the default and release branch. Branch from it (`feature/<TICKET>` or `bug/<TICKET>`) and open a pull request back into it.
- `main` is protected: changes land only through a pull request with one approval and passing checks. Merge with a merge commit; do not force-push `main`.
- `epic/ice-1.2.0.0` is an old line already contained in `main`; do not target it.

## Commit & Pull Request Guidelines
- Commit subjects and PR titles start with the ticket key, then a short imperative summary: `RED5DEV-123: Fix candidate comparator`. Do not put the key at the end or in brackets, and do not use `fix:`/`feat:` prefixes. Version bumps without a ticket stay as `Update version to 1.2.x`.
- Keep commits focused on one logical change; run the formatter before committing.
- Do not stage generated output: `target/`, `classes/`, `junit-reports/`, IDE files, `graphify-work/`.
- PR descriptions use the sections of `.github/pull_request_template.md` (Summary, Testing, Checks): list the tests run (`mvn test...`) and call out Docker requirements for integration tests.
- The repository is public: no internal links, customer names or environment details in code, docs, commits or PR text.

## CI Checks
Every pull request to `main` runs `ci-build` (`mvn verify` on Java 21 with `StunTestSuite`, then a check that the formatter left no diff), `ci-yaml`, `ci-actionlint`, `sast-trivy` and `sast-gitleaks`. The Docker-based `IntegrationTestSuite` is not run in CI. See `CONTRIBUTING.md` for the local commands.

## Security
- Never commit secrets: Maven `settings.xml` with repository credentials, TURN/STUN server credentials, keystores (`*.jks`, `*.p12`, `*.pem`), `.env` files. Tests create their own throwaway credentials.
- `sast-gitleaks` scans every PR; a finding blocks the merge. If a secret was committed, tell the team so it is rotated — removing it in a later commit does not remove it from history.
- `sast-trivy` baselines live in `.trivyignore.yaml`; every entry needs a `statement` explaining why it is accepted.

## Configuration & Debugging Tips
Logging is configured via `src/test/resources/logback-test.xml` and `src/test/resources/logging.properties`. When diagnosing ICE flow, the `Agent`, `ConnectivityCheckClient/Server`, and `CheckList` classes are key entry points.
