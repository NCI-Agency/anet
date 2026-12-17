# ANET: instructions for AI coding agents

ANET (Advisor Network) is a Spring Boot (Java) and GraphQL server with a React (TypeScript) client, on PostgreSQL, with Keycloak for authentication.

This file follows the order of a contribution: understand, set up, implement, test, commit, push and open a pull request.

## 1. Understand

Read `CONTRIBUTING.md`, `docs/dev-setup.md`, `docs/backend-overview.md` and `docs/frontend-overview.md` before larger changes.

- `src/main/java/mil/dds/anet/`: server code: `beans`, `database` (DAOs), `resources` (GraphQL endpoints), `search`, `services`, `threads`, `utils`.
- `src/main/resources/`: `anet-schema.yml` (dictionary schema), `db-changelog.yml` and `migrations.xml` (Liquibase), email templates.
- `src/test/java/mil/dds/anet/`: server tests. `src/test/resources/anet.graphql`: the GraphQL schema the test client is generated from.
- `client/src/`: React client. `client/tests/`: `jest`, `playwright` (page objects in `pages/`), `e2e`, `sim`.
- `anet-dictionary.yml`: the dictionary of the development and test environment. `insertBaseData-psql.sql`: demo data.

## 2. Set up and run

Run everything through Gradle, so the Node.js and Yarn versions configured in `build.gradle` are used. Details are in `docs/dev-setup.md`.

| Purpose | Command |
| --- | --- |
| Database, Keycloak and SMTP in Docker (test environment) | `./gradlew -PtestEnv dockerCreateDB dockerStartDB dockerConfigureKeycloak dockerStartKeycloak dockerCreateFakeSmtpServer dockerStartFakeSmtpServer` |
| Run the server on the test database (port 8180) | `./gradlew -PtestEnv run` |
| Regenerate the GraphQL schema (server running) | `./gradlew yarn_run_generate-graphql-schema` |

- Start work on a branch named after the Azure Boards item, `AB-<id>-<short-description>`, from the current `main`. One issue or concern per branch.
- `dbLoad`, `ANET_DB_DROP=true` and recreating the database container destroy data. Don't run them against a database you didn't create for the task.

## 3. Implement

Follow the code around you, and:

**Java**
- Google Java Style through Spotless; no wildcard imports (Spotless can't fix those). No double blank lines.
- Order of declarations in a bean (see `Organization`, `Location`):
  1. constants and nested enums;
  2. fields, a new one after the existing ones;
  3. the methods of each field, in the order of the fields, a new field's after the existing ones: `getX()` then `setX()`; for a list loaded from the database `loadX()`, `getX()`, `setX()`; for a foreign object `loadX()`, `setXUuid()`, `getXUuid()`, `getX()`, `setX()`. Methods derived from a field go with it;
  4. implementations of interface methods (`compareTo`, `customFieldsKey`, `customSensitiveInformationKey`), then `equals`, `hashCode`, `toString`, `getObjectLabel`;
  5. static helpers last.
- `get…()` never touches the database and returns what is in memory; `load…(GraphQLContext)` queries if needed.
- A reference to another record is a `ForeignObjectHolder`, as `Organization.parentOrg`: `loadX()` returns the held object, or loads it and keeps it; `getXUuid()` and `setXUuid()` are `@JsonIgnore`; add a `@GraphQLInputField` setter only when clients may set the reference.
- Load related records through the entity and the request context (`entity.loadX(context)`), so data loaders batch and cache, rather than with `dao.getByUuid()`. Don't query the user of the request again: take it from the context. The data loaders of `AnetObjectEngine.getContext()` neither batch nor cache, so avoid it in loops.
- Name every SQL statement with a comment, as in `/* getPersonByUuid */ SELECT …`: query statistics are counted by these names.
- Resources are not transactional: validate everything before the first write.
- Searchers select only the requested columns plus `minimalFields`; anything an authorization check needs must be in `minimalFields`.
- GraphQL: prefer a new mutation over a new argument on an existing one, which changes every generated call in the test client. After a schema change, regenerate `src/test/resources/anet.graphql` against a server on the test database, and check that the diff holds only the intended change.

**Database (Liquibase, `migrations.xml`)**
- Never change a released change set; add a new one.
- Put new change sets before the comment "Keep this change set as the last one in the change log": the full-text search change set after it is re-run whenever it changes and may use the new tables.
- New uuid columns get `type="uuid"`; `${uuid_type}` is a varchar, and a foreign key from it to a uuid column fails.
- The demo data (`insertBaseData-psql.sql`) is loaded after the migrations; keep it as a migrated database would be. `TRUNCATE … CASCADE` follows foreign keys whatever their values.
- A new dictionary entry (`fields.…`) needs a matching entry in `anet-schema.yml`: the server refuses to start with an invalid dictionary.

**Client**
- TypeScript function components with Formik and react-bootstrap; GraphQL fragments in `client/src/constants/GraphQLDefinitions.ts`.
- Prettier (no semicolons, no trailing commas, `arrowParens: "avoid"`) and ESLint. The TypeScript compiler already reports errors on `main`: don't add new ones (compare `npx tsc --noEmit -p . | grep -c "error TS"` in `client/` before and after).

## 4. Test

| Purpose | Command |
| --- | --- |
| Server tests | `./gradlew -PtestEnv cleanTest test` |
| Client tests (need a server on the test database) | `./gradlew yarn_run_test-jest`, `yarn_run_test-playwright`, `yarn_run_test-e2e` |
| Simulator | `./gradlew yarn_run_sim` |

- New features need tests (`CONTRIBUTING.md`): server tests in `src/test/java`, browser tests with page objects in `client/tests/playwright/pages`.
- The server tests drop, migrate and load the test database themselves. Test runs on one machine share that database and port 8180, so run one suite at a time.
- Don't nest `withCredentials` in server tests: the inner call clears the outer credentials.
- A test that changes demo data other tests rely on (such as moving a user to another tenant) restores it in `finally`.
- Fix the cause of a flaky test; don't add retries, skips or longer timeouts.

## 5. Format, check and commit

| Purpose | Command |
| --- | --- |
| Format Java | `./gradlew spotlessApply` |
| Format and lint the client | `./gradlew yarn_run_prettier:format`, `./gradlew yarn_run_lint:fix` |
| Checks as in CI, without tests | `./gradlew check -x test prettierCheck yarn_run_lint` |

- Stage files by name: a working tree often holds untracked local files (dictionaries, scripts) that don't belong in a commit.
- Keep a [clean history](https://epage.github.io/dev/commits/): each commit is one coherent change that builds and passes its tests. Otherwise the pull request may be squash-merged.
- Commit titles start with the item, `AB#<id> Title`, as on `main` (the template writes `repo#issue: Title`). Follow [these 7 rules](https://chris.beams.io/posts/git-commit/):
  1. a blank line between subject and body;
  2. a subject of about 50 characters, 72 at most;
  3. the subject starts with a capital letter;
  4. no full stop at the end of the subject;
  5. the subject in the imperative: "Refuse merges …", not "Refused" or "Refuses";
  6. the body wrapped at 72 characters;
  7. the body explains what changed and why, not how.

## 6. Push and open a pull request

- Pull requests go against `main`, one issue or concern each. CI runs the checks, the server tests (with and without custom fields), the client tests and the simulator; fix every failure.
- The pull request template is `docs/pull_request_template.md`. The description follows it: the change and why, `Closes #…` where there is an issue, what changes for users, superusers, administrators, platform administrators and system administrators (configuration, migration, documentation, GraphQL schema), and the checklist. Describe the behaviour users see.
