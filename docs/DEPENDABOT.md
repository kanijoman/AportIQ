# Dependabot

AportIQ uses GitHub Dependabot to keep its build stack and CI actions current.

## Scope

- **Gradle**: build plugins and dependencies declared in Gradle files and the Version Catalog (`gradle/libs.versions.toml`).
- **GitHub Actions**: actions referenced by workflows under `.github/workflows/`.

## Schedule and pull requests

Dependabot checks both ecosystems every Monday at 08:00 (`Europe/Madrid`). It opens pull requests rather than changing the default branch directly.

Gradle updates are proposed separately so that changes to the Android Gradle Plugin, Kotlin, KSP, Compose, Room and application libraries can be reviewed and tested as distinct compatibility changes. Minor and patch updates to GitHub Actions are grouped to reduce review noise; major action updates remain separate.

The limit is five open Dependabot pull requests per ecosystem. Commit messages use `chore(deps)` for Gradle and `chore(ci)` for GitHub Actions.

## Review and merge policy

Dependabot is an update proposal mechanism, not an automatic approval mechanism.

- Every pull request must pass the repository's required CI checks.
- Review release notes and compatibility requirements, especially for Gradle, AGP, Kotlin, KSP, Compose and Android SDK changes.
- Do not merge a dependency update solely because CI is green; assess runtime, persistence and accounting-related regression risk.
- Keep versions explicit in the Version Catalog and build configuration. Do not introduce dynamic versions or unbounded version ranges.
- Prefer one coherent toolchain change at a time. If a set of versions must move together, coordinate them in a dedicated pull request.

## Operational notes

Dependabot's Gradle ecosystem supports Gradle version catalogs and the Gradle wrapper. **The repository does not currently contain the Gradle Wrapper** (`gradlew` and `gradle/wrapper/gradle-wrapper.properties`), so this configuration will update declared Gradle dependencies and plugins but cannot yet propose wrapper distribution updates. Add and commit the wrapper in a separate foundation task to enable that capability.

Dependabot configuration is read from `.github/dependabot.yml`; GitHub reports configuration errors in the repository's Dependabot alerts/Insights area and in its update logs.
