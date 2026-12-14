# Setting up your Developer Environment (gradle, node, Chrome/Firefox)
This section describes the recommended Developer Environment and how to set it up.  You are welcome to use any other tools you prefer.

## Download open source software
1. [JDK](https://openjdk.java.net/install/).  The Java version to be used can be found in [`build.gradle`](../build.gradle). This can also be either installed, or downloaded as a .zip.  If you do not use the installer, be sure to set the `JAVA_HOME` environment variable to the location of the JDK.
1. [git](https://git-scm.com/).  While this is not required, it is highly recommended if you will be doing active development on ANET.

## Download ANET source code
1. Checkout the [source code](https://github.com/NCI-Agency/anet) from GitHub.
    ```shell
    git clone git@github.com:NCI-Agency/anet.git
    ```
1. Install the recommended git hooks
    ```shell
    cd anet
    git config core.hooksPath scripts/githooks
    ```

### Possible Problems
- **You cannot access [the source code repo](https://github.com/NCI-Agency/anet).** Solution: Get someone who does have admin access to add you as a collaborator. Ensure that you have the correct public key installed to GitHub. See [_Connecting to GitHub with SSH_](https://help.github.com/articles/connecting-to-github-with-ssh/) for more information on troubleshooting this step.
- **The git clone command takes a long time, then fails.** Solution: Some networks block ssh. Try using the `https` URL from GitHub to download the source code.

## Set Up Gradle
The frontend is run with [`yarn`](https://yarnpkg.com/).  We recommend running the backend [`gradle`](https://gradle.org/) if you are only doing frontend development.

1. Set up [Gradle](https://gradle.org/)
    1. This step is not needed unless want to use other settings and passwords than the default ones (see `build.gradle` for the defaults). You can define custom settings in a local settings file as follows:
    1. Open a command line in the `anet` directory that was retrieved from GitHub.
    1. Create a new empty file at `localSettings.gradle`. (`touch localSettings.gradle` on linux/mac).  This will be a file for all of your local settings and passwords that should not be checked into GitHub.
1. Update the settings in `application.yml` for your environment.  See the [ANET Configuration documentation](INSTALL.md#anet-configuration) for more details on these configuration options.


## Set Up Docker
Several of the components used by the back-end run as Docker containers. Make sure you have at least [Docker Engine](https://docs.docker.com/engine/install/) (a.k.a. Docker CE) installed.
Check that you can [manage Docker as a non-root user](https://docs.docker.com/engine/install/linux-postinstall/#manage-docker-as-a-non-root-user).

You may opt to manage containers using a GUI like Docker Desktop, Rancher Desktop or Podman Desktop. Be aware that
several of these use their own Docker context, which you can see with:
```shell
docker context ls
```
Output can be something like:
```
NAME              DESCRIPTION                               DOCKER ENDPOINT
default *         Current DOCKER_HOST based configuration   unix:///var/run/docker.sock
desktop-linux     Docker Desktop                            unix:///home/developer/.docker/desktop/docker.sock
rancher-desktop   Rancher Desktop moby context              unix:///home/developer/.rd/docker.sock
```
You can always switch contexts with:
```shell
docker context use NAME
```
e.g.
```shell
docker context use default
```
If your container management GUI uses a different endpoint, make sure that the Gradle build and your GUI agree.
You should add a small configuration section to your `localSettings.gradle` and `localTestSettings.gradle`:
```groovy
docker {
  url = 'unix:///home/developer/.docker/desktop/docker.sock' // Use Docker Desktop context
}
```
Copy the endpoint you want to use.

If you also want to be able to manage the containers from your IDE, make sure to configure the same there too.
E.g. for IntelliJ this would be under Services, then Docker, then Connections From Contexts, then double-click on the
context you want to connect to.

## Java Backend

### Development database backend configuration

1. Use [PostgreSQL](https://www.postgresql.org/) for your database. You can run it entirely on your local machine and develop offline.
   1. PostgreSQL
        1. This is the default, so you don't need to do anything special
        1. If you want to change any of the default database settings (see `build.gradle` for the defaults), you can paste them as following in your `localSettings.gradle` file (do it for the ones you want to change and with the correct values):
            ```groovy
            run.environment("ANET_DB_USERNAME","username")
            run.environment("ANET_DB_PASSWORD", "password")
            run.environment("ANET_DB_SERVER", "db server hostname")
            run.environment("ANET_DB_NAME","database name")
            ```

### Setup development database

Gradle creates new development and test containers from `postgres:latest` by default. Set `DB_VERSION` only when you need a specific image tag. `dockerStartDB` starts an existing container with its original image.

To keep data from a container running an older PostgreSQL major version, stop ANET and take the dump while the old container is still running. Stop and rename the old container, then run `./gradlew dockerCreateDB dockerStartDB` to create a container from the current image with a new data volume. Restore the dump before starting ANET. Follow the [PostgreSQL upgrade procedure](INSTALL.md#upgrade-an-existing-postgresql-database-to-18) for the dump, restore, and verification steps.

For disposable databases, run `./gradlew dockerStopDB dockerRemoveDB`, followed by `./gradlew dockerCreateDB dockerStartDB`. Use `-PtestEnv` for the test container.

1. Create the DB Docker container and the initial database: `./gradlew dockerCreateDB`
1. Start the DB Docker container: `./gradlew dockerStartDB`
1. Run `./gradlew run` to download all dependencies (including client dependencies like nodejs and yarn), build the project, and start the server.
    When starting the server, database migrations are run automatically, and the initial data is loaded.
    1. The database schema is stored in [`src/main/resources/migrations.xml`](../src/main/resources/migrations.xml).
    1. The initial data is stored in [`insertBaseData-psql.sql`](../insertBaseData-psql.sql).
    1. If for some reason you want to re-load the initial data, run: `./gradlew dbLoad`.

### The Base Data Set
Provided with the ANET source code is the file `insertBaseData-psql.sql`.  This file contains a series of raw SQL commands that insert some sample data into the database that is both required in order to pass all the unit tests, and also helpful for quickly developing and testing new features.  The Base Data Set includes a set of fake users, organizations, locations, and reports.  Here are some of the accounts that you can use to log in and test with:

| User              | username | tenant       | organization        | position               | role                                                            |
|-------------------|----------|--------------|---------------------|------------------------|-----------------------------------------------------------------|
| Erin Erinson      | erin     | Tenant #1    | EF 2.2              | EF 2.2 Advisor D       | Regular user who can also approve their own reports             |
| Rebecca Beccabon  | rebecca  | Tenant #1    | EF 2.2              | EF 2.2 Final Reviewer  | Superuser                                                       |
| Arthur Dmin       | arthur   | Tenant #1    | ANET Administrators | ANET Administrator     | Platform administrator, for all tenants                         |
| Michael Scott     | michael  | Tenant #1    | EF 5                | EF 5 Admin             | Platform administrator, for all tenants                         |
| Mads Madsen       | mads     | Tenant #1    | ANET Administrators | Tenant #1 Admin        | ANET administrator, for their own tenant                        |
| Jack Jackson      | jack     | Tenant #1    | EF 2.1              | EF 2.1 Advisor B       | Regular user                                                    |
| Henry Henderson   | henry    | Tenant #1    | EF 2.1              | EF 2.1 Superuser       | Superuser                                                       |
| Mona Mover        | mona     | Tenant #1    | TAAC-N              | TAAC-N Advisor         | Regular user, for testing moves between tenants                 |
| Steve Steveson    | -        | Tenant #1    | MoD                 | Cost Adder             | Interlocutor, not an ANET user                                  |
| Ihave Noposition  | nopos    | Tenant #1    | -                   | -                      | Regular user without a position                                 |
| Quinn Quimby      | quinn    | Department Q | Dept Q              | Dept Q Admin           | ANET administrator, for their own tenant                        |
| Quentin Quill     | quentin  | Department Q | Dept Q              | Dept Q Investigator    | Regular user                                                    |
| Bonny Bonnsdottir | bonny    | -            | -                   | -                      | Not in ANET yet; logging in starts the onboarding of a new user |

To log in as one of the base data users, when prompted for a username and password, enter their username as both the username and the password. See [Users defined locally in the realm](keycloak.md#dev-users) for all users who can log in.

### Developing
1. When starting the server, database migrations are run automatically.
    For background info on some of these Liquibase commands, see: https://www.dropwizard.io/en/latest/manual/migrations.html
    1. You may need to occasionally destroy, re-migrate, and re-seed your database if it has fallen too far out of sync; you can do this with `env ANET_DB_DROP=true ./gradlew run` -- BE CAREFUL, this **will** drop and re-populate your database unconditionally!
1. Make sure the [Keycloak authentication server](keycloak.md#dev) is started (in a Docker container) in your local development environment: `./gradlew dockerConfigureKeycloak dockerStartKeycloak`
1. Run `./gradlew run` to run the server via Gradle
    1. If you have set **smtp: disabled** to **true** in `application.yml`, you're good to go; otherwise, you can start an SMTP server (in a Docker container) in your local development environment: `./gradlew dockerCreateFakeSmtpServer dockerStartFakeSmtpServer`
    1. The following output indicates that the server is ready:
        ```
        INFO  [2017-02-10 16:44:59,902] org.eclipse.jetty.server.Server: Started @4098ms
        > Building 75% > :run
        ```
1. Go to [http://localhost:8080/](http://localhost:8080/) in your browser.
    1. When prompted for credentials:
        - **Username:** `erin`
        - **Password:** same as username
    1. You will get an error about a missing `index.ftl` file; this is expected and means the backend server is working. The error looks like:
        ```
        ERROR [2017-02-10 16:49:33,967] javax.ws.rs.ext.MessageBodyWriter: Template Error
        ! freemarker.template.TemplateNotFoundException: Template not found for name "/views/index.ftl".
        ```

    The web page will say ***Template Error***

1. If you want to see the app running, continue to the [React Frontend](#react-frontend) instructions.

## Testing
### Initial Setup Test Database
First [configure the database backend](#development-database-backend-configuration).
The following instructions initialize a database for testing purposes, within the database container.
Use the `-PtestEnv` property to access the test environment settings in `gradle`.
1. Create the PostgreSQL Docker container and test database `./gradlew -PtestEnv dockerCreateDB`
1. Start the PostgreSQL Docker container: `./gradlew -PtestEnv dockerStartDB`
1. Run `./gradlew -PtestEnv build` to download all dependencies and build the project.

#### Override Default Gradle Settings
Override the default gradle settings if you want to run your tests on a different database:
1. Open a command line in the `anet` directory that was retrieved from GitHub.
1. Create a new empty file at `localTestSettings.gradle`. (`touch localTestSettings.gradle` on linux/mac).  This will be a file for all of your local test settings and passwords that should not be checked into GitHub.

### Server side tests
1. The tests always start with a clean test-database
1. Make sure the Keycloak authentication server is started (in a Docker container) in your local development environment: `./gradlew dockerConfigureKeycloak dockerStartKeycloak`
1. Start a test SMTP server (in a Docker container) in your local development environment: `./gradlew -PtestEnv dockerCreateFakeSmtpServer dockerStartFakeSmtpServer`
1. Run the server side tests with a clean build: `./gradlew -PtestEnv cleanTest test`

Note that the server-side tests use the [GraphQL Java Generator](https://github.com/graphql-java-generator/graphql-gradle-plugin-project) to generate Java test classes from the GraphQL schema. If you have changed the schema, you need to update it before you can run the tests (especially if you want to test your schema changes). Since the schema is derived from the GraphQL service endpoint, you need to take the following steps for updating it:
1. Start the server: `./gradlew run`
1. Generate the schema: `./gradlew yarn_run_generate-graphql-schema`
1. Check the generated schema, e.g.: `git diff src/test/resources/anet.graphql`

If you have updated the generated schema and need to update the generated Java classes, you can run:
1. `./gradlew generateClientCode` to re-generate the Java sources
1. `./gradlew compileTestJava` to re-generate the Java sources *and* compile them into Java class files

### Client-side tests
#### How the client-side tests work
The browser regression suite uses Playwright Test with Chromium. Specs are multi-step scenarios: cases run sequentially and share a browser context within their spec; different specs have separate contexts and run in parallel. Each dependent scenario file explicitly creates its context and page objects in `test.beforeAll`, closes the context in `test.afterAll`, and uses serial mode so a failed step stops the remaining dependent steps. Independent scenarios and single-test files use the built-in `page` fixture. `fullyParallel: false` controls scheduling; serial mode additionally skips downstream dependent cases after a failure. Keep each case as a named `test`, not a `test.step`, so JUnit retains the original scenario names. Do not enable `fullyParallel` without first making their browser and database state independent. Failed cases produce screenshots, traces, HTML reports, and JUnit results under `client/build`.

Regression page modules export classes constructed with a Playwright page, for example `new Home(page)`. They do not use a global current-page binding or singleton instances. Use native locator actions and waits, retrying `expect` assertions, and explicit loops rather than compatibility helpers. When passing an instance method as a callback, retain its receiver with an arrow function or `.bind(instance)`.

The `./gradlew yarn_run_*` commands use the Node.js version configured in `build.gradle`. When invoking Yarn directly, use that same runtime rather than an older shell default; some existing E2E tests require newer JavaScript APIs such as `RegExp.escape`.

The E2E suite (`test-e2e`) also uses Playwright, in a dedicated CI job with a separate database and server. Its scenarios share seed data; permission, position and report workflows run serially within their respective specs. Both browser suites use the worker settings in `client/config/playwright-common.config.js` (overridable with `PLAYWRIGHT_WORKERS`) and run without retries.

The tests are reliant on the data looking pretty similar to what you'd get after a fresh run of `insertBaseData-psql.sql`. If the tests crash and do not complete, they could leave the data set in a state which would cause future test runs to fail. Make sure you start with a clean test-database.

#### Prerequisites
1. The tests always start with a clean test-database
1. Start a test SMTP server (in a Docker container) in your local development environment: `./gradlew -PtestEnv dockerCreateFakeSmtpServer dockerStartFakeSmtpServer`
1. In order to run the client-side tests you must start a server using the test-database: `./gradlew -PtestEnv run`
1. Optionally, make sure you have the proper Node.js and Yarn in your path (see the [React Frontend](#react-frontend) instructions).

Run `./gradlew yarn_run_lint:fix` to automatically fix some kinds of lint errors.
Run `./gradlew yarn_run_prettier:format` to reformat the JavaScript code according to our style guide.

#### Client-side testing locally
To run the tests locally, make sure you have the server using the test-database running as above.
1. Run the client side E2E tests against the test database: `./gradlew yarn_run_test-e2e`
1. Install the Playwright Chromium browser: `./gradlew yarn_run_install-playwright`
1. Run the client side Playwright tests against the test database: `./gradlew yarn_run_test-playwright`
1. Run the client side jest tests against the test database: `./gradlew yarn_run_test-jest`
1. Or run all client side tests against the test database: `./gradlew yarn_run_test-all`

To reproduce the two regression browser CI jobs on Linux, run `./scripts/test-playwright-ci.sh` from the repository root. It starts the test services, installs Chromium, and runs both dictionary configurations with a fresh ANET server and test database for each. Keep port 8180 free before running it. Reports and server logs are retained under `client/build/local-ci`.

Install Chromium before the first E2E run: `./gradlew yarn_run_install-playwright` (includes Linux system dependencies), or `./gradlew yarn_run_install-playwright-browser` if system dependencies are already installed.

The E2E configuration is `client/config/playwright-e2e.config.js`. Import `test` and `expect` directly from `@playwright/test` and use the built-in `page` fixture, locators and retrying assertions. Scenarios live in `client/tests/e2e/specs/`. Page objects in `client/tests/e2e/pages/` receive that page explicitly; reusable widget interactions live in `client/tests/e2e/components/`. `LoginPage` waits for ANET to render after the Keycloak redirects. Each E2E test gets a fresh browser context; the report approval scenarios run in a serial group because they depend on a report created by an earlier test.

Use `expect` from `@playwright/test` in both browser suites and the built-in Jest `expect` in unit tests. Chai imports are prohibited in all client tests. Page objects should expose locators for assertions: prefer `await expect(locator).toHaveText(...)`, `toHaveValue(...)`, and `toHaveCount(...)` over asserting captured text or arrays. Use `toHaveURL` and `toHaveTitle` for navigation checks. Reserve `expect.poll` for computed conditions without a matching locator assertion, and keep its callbacks free of actions such as opening a filter.

Playwright actions already wait for their required element state. Avoid extra attached/visible/clickable waits immediately before an action, but retain waits for application state such as completed searches and closed modals. Fill rich-text editors and blur them before saving: `RichTextEditor` flushes pending serialization on blur, so an additional fixed delay is unnecessary.

When comparing browser-test runtime, use the same machine, dictionary, and worker count, with a freshly seeded test database for each run. Run complete spec files when repeating scenarios: dependent cases cannot safely be repeated in isolation. A faster run must preserve coverage and pass without additional skips or retries.

To debug interactively, run `PWDEBUG=1 ./gradlew yarn_run_test-e2e`. To select a scenario, run from `client/`: `yarn run test-e2e --grep "Home Page"`.

JUnit results are written to `client/build/test-results/e2e-test-results.xml`. HTML reports are in `client/build/e2e-report`, with traces and screenshots for failed tests in `client/build/test-results/e2e-artifacts`. CI uploads these with the server and client logs.

### Simulator
ANET has a simulator that can exercise of the functions. It is located in 'client/test/sim'. It works by interfacing with ANET through GraphQL queries. The simulator executes `stories` which are assigned to different user types and have different probabilities.

The simulator can be started by running './gradlew yarn_run_sim'.

## React Frontend
All the frontend code is in the `client/` directory.

### Initial Setup
1. You can run all client-side scripts via Yarn through Gradle. Otherwise, make sure you have the proper Node.js and Yarn in your path; example:
    ```shell
    export YARN_HOME=<anet_root_path>/.gradle/yarn/yarn-v1.22.15
    export NODEJS_HOME=<anet_root_path>/.gradle/nodejs/node-v14.18.1-linux-x64
    export PATH="$YARN_HOME/bin:$NODEJS_HOME/bin:$PATH"
    cd client/
    ```
    _Note_: Node.js and Yarn versions might have changed in the meanwhile, check inside `<anet_root_path>/.gradle/nodejs/` and `<anet_root_path>/.gradle/yarn/` for which versions are being used and change the path accordingly.
1. Run the server: `./gradlew yarn_run_start`
1. Go to [http://localhost:3000/](http://localhost:3000/) in your browser.
    1. When prompted for credentials:
        - **Username:** `erin`
        - **Password:** same as username

NB: You only need node.js and the npm dependencies for developing. When we deploy for production, everything is compiled to static files. No javascript dependencies are necessary on the server.

## Development Mode
To simulate a "new user" in development mode, create a new user in the Keycloak realm, then log on to ANET as that user. This will start the new user workflow (onboarding). Note: if you enter an unknown username, ANET will reject you.
