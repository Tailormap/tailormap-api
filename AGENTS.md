# Project overview

This project is the Tailormap API, it provides the webserver and backend API for the Tailormap frontend.
The Tailormap frontend (tailormap-viewer) is written in Angular and developed in a separate repository that can be found
at: https://github.com/Tailormap/tailormap-viewer.

These instructions are for AI coding agents (such as GitHub Copilot and Claude Code). They only contain what is
specific to this project.

# Development environment

- Tailormap API is written in **Java 25** using **GeoTools 35.x**, **Hibernate 7.4.x** and **Spring Boot 4.1.x** and
  leverages **OpenApi 3.0.4**. Tests use JUnit 6 (Jupiter).
- Maven (`pom.xml` in the root of the repository) manages the dependencies, generates code from the OpenAPI
  definitions and builds the project.
- REST controllers in the `org.tailormap.api.controller` package use the definitions in the
  `src/main/resources/openapi/viewer-api.yaml` description.
- REST controllers for administrators (the admin interface) in the `org.tailormap.api.controller.admin` package use
  the definitions in the `src/main/resources/openapi/admin-schemas.yaml` description, any controllers in this package
  should preferably use Swagger annotations such as `@Operation` and `@ApiResponse`.

## Required before each commit

- **Code Formatting**: Ensure code is formatted according to the project's style guide using `mvn spotless:apply`.
- **Code Linting**: Run `mvn pmd:check` to check the PMD rules. `mvn install` also runs them, but it runs the
  integration tests too (see "Running tests").
- **Comments**: Write each paragraph of a `//` comment as one long line and let `mvn spotless:apply` wrap it; don't
  wrap by hand. Spotless wraps `//` lines that are too long but never joins lines that are already wrapped, so wrapping
  by hand leaves short orphan lines. When editing an existing `//` comment, join its lines first. Javadoc is re-wrapped
  anyway (separate paragraphs with `<p>`). Don't use `/* */` for longer comments: Spotless doesn't wrap those.
- **Language**: Use American English in code, comments, documentation, commit messages and error messages (e.g.
  "behavior", "color", "initialize", "authorization").

# Best practices

## General guidelines

- Do not suggest changes to the project structure, such as renaming files or directories, unless it is necessary for
  the implementation of the feature or fix.
- Do not suggest changes to the project's build system, such as switching to a different build tool.
- Never suggest code using deprecated libraries or methods.
- This is a public repository: don't mention private repositories, customers, hostnames, environments or other private
  details in code, comments, commit messages or pull requests. The HTM Jira issues are only readable by the team: an
  issue key (as in commit titles) is fine, and so is summarizing what the issue is about, without private details.
- Use snake case method names in test classes, e.g., `should_return_true_when_input_is_valid()`.

## Keep it simple

- Handle the cases that occur in practice, not every case a spec or a type allows. Reject an unsupported rare case
  with a clear error instead of handling it (e.g. paging with WFS 1.1.0 gives an error).
- Rely on the known behavior of the clients and systems this code works with (the viewer, GeoServer, MapServer,
  GeoTools) instead of guarding against hypothetical input or responses. Only support what clients actually send.
- Prefer the general error handling over special errors for specific failures. Don't assert on exact messages from
  third-party libraries or servers.
- Don't duplicate validation or tests of what a shared helper or another layer already guarantees (e.g. XXE
  protection is tested for `SecureXmlFactories`, not again for every parser that uses it).
- Don't write regexes to cover hypothetical input variations; prefer simple string operations or a real parser.
- Security is the exception: validate and reject untrusted input completely, also for cases that are unlikely in
  practice (see "Untrusted input" below).
- When in doubt, write the shortest change and name the cases it doesn't handle, instead of handling them.

## Reuse

- **Existing helpers**: Check for existing helpers before writing a new one, in `org.tailormap.api.util`,
  `org.tailormap.api.persistence.helper` and `org.tailormap.api.geotools`.
- **Dependencies**: Don't re-implement generic functionality that dependencies already provide, such as string
  methods, the root cause of an exception (with cycle protection) or stream functions. Check Spring, commons-lang3 and
  commons-io first. Suggest adding a well-known library (such as another Apache Commons library) rather than writing
  generic functionality.
- **Library bugs**: Prefer fixing a library upstream (e.g. GeoTools) over a workaround here. For a workaround that is
  needed anyway, suggest a Jira issue to fix it upstream, and add a `// TODO` comment at the workaround linking the
  upstream issue, so it can be removed once the upstream fix is available.

## Preventing Bugs

- **Strict types**: Make types and data strict instead of checking defensively (e.g. return an empty list instead of
  `null`, so callers only check `isEmpty()`; or make a value non-null in the model and the database and annotate it
  with JSpecify `@NonNull`, so code doesn't check it everywhere). Mark values that can be null with JSpecify
  `@Nullable`. Use `jakarta.validation.constraints.NotNull` only for Bean Validation (entities, request bodies,
  `@Validated` beans), not to document nullness of other parameters.
- **Pitfalls**: Where a well-known API has a pitfall that is easy to fall into and a simple alternative exists, use the
  alternative (e.g. `String.split()`), even when the current code would not hit the pitfall.
- **Timeout units**: `tailormap-api.timeout` is in milliseconds, but many GeoTools parameters are in seconds (e.g.
  `JDBCDataStoreFactory.MAXWAIT`, the WFS `TIMEOUT`). Check the unit of every timeout passed on.
- **PMD rules**: When a pitfall or a mistake can be detected in code, suggest a custom PMD rule in
  `build/qa/PMD-ruleset_for_TM.xml` (or enabling an existing PMD or Error Prone check) instead of relying on a written
  rule alone, like the existing rules (e.g. counting features with `WFSHitsCountUtil`, parsing XML with
  `SecureXmlFactories`). Also consider one when a bug is fixed that a rule could have prevented. PMD runs in
  `mvn verify`, not in `mvn test`; run `mvn pmd:check` to check the rules without the full build.

## Testing

- **Tests**: Add tests for new features and bug fixes. For a bug fix, write a test that fails first. If a test is specific for a bugreport annotate it with the `org.junitpioneer.jupiter.Issue` eg. `@Issue("https://b3partners.atlassian.net/browse/JIRA-1234")` (replace with the actual issue key).
- **Test data**: When a new feature or integration test needs configuration (a service, feature source, layer, app or
  drawing), suggest adding it to `PopulateTestData`, so the test runs against the real configuration and services
  instead of mocks.
- **Repository event handlers**: Test a handler that reads the database with an integration test. A mocked repository
  doesn't show the open persistence context of a Spring Data REST request or flushing.
- **HTTP servers in tests**: When a test needs an HTTP server (e.g. to check the requests an HTTP client sends), use
  OkHttp's `MockWebServer` (`mockwebserver3`, with the `@StartStop` JUnit extension) instead of `com.sun.net.httpserver.HttpServer`
  or a hand-written server. Enqueue responses with `MockResponse` and check requests with `takeRequest()`.

### Running tests

- Use `mvn test` to run all unit tests.
- Use `mvn test -Dtest=MyClassTest -Dsurefire.failIfNoSpecifiedTests=false` to run the unit tests of one class.
- Integration tests (`*IntegrationTest`) are not run by `mvn test`, only by the failsafe plugin in `mvn verify`. They
  need the PostgreSQL database and the spatial test databases.
- Before the integration tests, `mvn verify` starts the app with the `populate-testdata` profile, which cleans the
  configuration database (`tailormap`) and fills it with `PopulateTestData` (the same happens when running the app
  with that profile). That database is for the tests only: for manual testing, run the app against a separate
  database (e.g. `SPRING_DATASOURCE_URL=jdbc:postgresql:tailormap_dev`), so the integration tests can be run at any
  time.
- Use `mvn -B -fae -e -DskipQA=true -Pqa-skip -Dspotless.apply.skip -Ddocker.skip=true -Ppostgresql verify -Dspring-boot.run.profiles=dev,populate-testdata,postgresql -Dspring-boot.run.arguments=--spatial.dbs.connect=true` to run all integration tests.

## Performance considerations

- **GeoTools data stores**: Dispose a data store opened with `openGeoToolsFeatureSource()` in a `finally` block with
  `featureSource.getDataStore().dispose()` (PMD rule `DisposeDataStore`).
- **Blocking**: Blocking the request thread while waiting for an external service or database is fine, this was
  chosen for simplicity. Use a separate thread managed by Spring, or a scheduled Quartz job, only for long-running or
  background tasks.
- **Transactions**: Don't keep a database connection while waiting for an external service (WFS, WMS, HTTP): a
  `@Transactional` method holds a connection for its whole duration, and a few slow requests can exhaust the
  connection pool (30 connections). Read what is needed from the database first, outside or in a short transaction,
  then call the service. `spring.jpa.open-in-view` is `false`, so in a controller of our own, lazy loading an entity
  outside a transaction fails. Spring Data REST does keep the persistence context open during its requests.
- **Caching**: There is no general caching layer (JPA entity cache, GeoTools data stores, HTTP responses) until the
  load justifies the complexity. A small, targeted in-memory cache is fine for a specific problem.

## Architecture

- **APIs**: The viewer API consists of hand-written controllers in `org.tailormap.api.controller`. Most of the admin
  API (`/api/admin`) is Spring Data REST, generated from the JPA entities and repositories (with projections). For
  admin logic, prefer a `@RepositoryEventHandler` in `org.tailormap.api.repository.events` or a validator in
  `org.tailormap.api.repository.validation` over a new controller. Custom admin controllers, for what Spring Data
  REST can't do, are in `org.tailormap.api.controller.admin`.
- **Viewer models**: The viewer (separate repository) has hand-written TypeScript models, not generated from the
  OpenAPI YAML. A change to the YAML or to an entity exposed by the admin API needs a matching change in the viewer.
  Avoid breaking changes (removing or renaming a property, making one required); if one is needed, name it in the
  pull request.
- **Single node**: Assume a single node, but don't add in-memory or static state that isn't needed, so running more
  nodes stays possible. Sessions are already stored in the configuration database. Tailormap usually doesn't do heavy
  processing itself, but delegates it to an external service or database.
- **Databases**: The `public` schema of the configuration database is mostly configuration, plus some bookkeeping
  (settings, password reset tokens). User data such as drawings is stored in the `data` schema. Attachments are stored
  in the database of the feature source as blobs, next to the features they belong to, not as files.
- **Configuration database access**: Use the JPA entities and repositories, not `JdbcTemplate` or `JdbcClient` (PMD
  rule `NoJdbcForConfigurationDatabase`). For a single value, add a query method with `@Query`. Exceptions: drawings
  in the `data` schema (PostGIS SQL), Flyway Java migrations and tests. Feature source databases are accessed through
  their GeoTools data store, and with JDBC where that isn't enough (attachments).
- **Spring Data REST exports**: Only repositories annotated with `@RepositoryRestResource` are exported
  (`spring.data.rest.detection-strategy=annotated`). Spring Data REST offers the query methods of an exported
  repository under `/search`, so annotate each one with `@RestResource(exported = true)` only when the admin frontend
  uses it, otherwise `@RestResource(exported = false)` (PMD rule `ExplicitRestResourceExport`).
- **Migrations**: Changes to `@Audited` entities are kept in the `history` schema (Hibernate Envers). A Flyway
  migration that changes the schema of an audited table must make the same change to `history.<table>_revisions`, and
  one that rewrites existing values must rewrite them in the revisions too, so old revisions stay readable. A migration
  that only inserts rows doesn't touch `history`.

## Security architecture

- **Authentication**: Local users (form login, `TailormapUserDetailsService`) and OIDC (`TailormapOidcUserService`:
  groups from the roles in the token plus the default authorities of the OIDC configuration, and group aliases).
  Sessions are stored in the configuration database (Spring Session JDBC), as JSON instead of Spring Session's
  default Java serialization (`JdbcSessionConfiguration`, with Jackson mixins such as `TailormapUserDetailsImplMixin`
  for the classes in the session). CSRF protection uses a cookie token for the frontend. The actuator endpoints have
  their own filter chain and the `actuator` group.
- **Authorization**: Groups have authorization rules (access type `read`) on applications, geo services, layers,
  pages and page tiles. Built-in groups are `anonymous`, `authenticated`, `admin`, `admin-stories`,
  `refresh-capabilities` and `actuator`. `AuthorisationService` checks an object and the objects above and below it
  in the hierarchy.
- **Viewer API**: The filter chain permits all requests to `/api/**` except the admin API. Access is checked per
  request by `@AppRestController` and `AppRestControllerAdvice` (application, service and layer). New viewer
  endpoints must use these instead of their own checks.
- **Admin API**: `/api/admin/**` requires the `admin` group (`refresh-capabilities` is enough for refreshing the
  capabilities of a service). An admin has access to everything. The `admin-stories` group is the only partial
  admin: it can create, change and delete stories applications (`ApplicationEventHandler`), upload new images
  (`UploadEventHandler`), list group names and read the catalog, services and feature sources
  (`ApiSecurityConfiguration`). It is not a harmless role: application rules don't limit it, so a stories application
  can show any layer that the service and layer rules allow. A partial admin must not be able to change what other
  applications use: check a POST to Spring Data REST too, it overwrites an existing entity when the body has its id.
- **Multi-tenant**: Only for viewer users: tenants can be separated with groups and rules on applications, services
  and layers. Every admin can see and change the configuration of all tenants, including service credentials.
- **Editing**: Any authenticated user with read access to an editable layer can edit its features; there are no
  separate edit rules yet. Drawings are owned by the username of the user who created them.
- **Proxy**: `GeoServiceProxyController` sends requests to a service with the credentials of the service, so it must
  only allow requests for the layer of the application. A secured service is not proxied for users who are not
  logged in. The account of the service usually has more rights than Tailormap exposes, and the service checks the
  rights of that account, not of the Tailormap user. So anything a request passes on to the service (parameters,
  filters, styles) can reach layers the user isn't allowed to see: allow only what the viewer needs.

## Security best practices

- **Untrusted input**: Treat all external input as untrusted, not only request parameters: data from the
  configuration and feature databases, capabilities and responses of external services, uploaded files and feature
  attributes can be attacker-controlled too (a compromised or malicious service, a value an editing user or an
  admin entered). Validate it, and escape or encode it for where it ends up (HTML, SQL, URLs, file paths, XML,
  HTTP headers).
- **Access checks**: Controllers using the `Application`, `AppTreeLayerNode`, `GeoService` or `GeoServiceLayer` model
  attributes must be annotated with `@AppRestController`, `AppRestControllerAdvice` resolves these and checks access
  (PMD rule `UseAppRestController`).
- **Filters**: Parse ECQL filters with `FilterUtil.parseFilter(...)`, not `ECQL.toFilter(...)` (PMD rule
  `UseFilterUtil`). Don't use the GeoTools `CQL` class at all, ECQL is a superset (PMD rule `NoCQL`).
- **XML parsing**: Create XML parsers with `SecureXmlFactories`, not the JAXP `newInstance()` methods, to prevent XXE
  (PMD rule `UseSecureXmlFactories`).
- **No Java serialization**: Don't use Java serialization (`ObjectInputStream`, `Serializable` objects) for anything
  stored or sent, use JSON (Jackson). Deserializing untrusted data can execute code, and stored objects break when a
  class changes. Spring Session's default was replaced with JSON for this reason; a new class stored in the session
  needs a Jackson mixin.
- **Secrets**: Passwords and secrets that the admin API accepts (service and OIDC credentials, user passwords) are
  write-only: `@JsonProperty(access = WRITE_ONLY)`, or a Jackson mixin for a generated class. That also keeps them out
  of the admin server-sent events, which use the same mapper. An empty value on update keeps the stored value: for a
  plain property, a private `@JsonSetter` that ignores an empty value (a PATCH is applied to the entity loaded from
  the database). For a property inside a generated class, which can't have that logic, a `@HandleBeforeSave` that
  reads the stored value from the database with a `@Query` that selects only that property (PMD rule
  `NoTransactionalRepositoryEventHandler` explains why that works). Don't find the entity to read a stored value:
  Spring Data REST keeps the persistence context open during a request (also with `spring.jpa.open-in-view=false`),
  so that returns the instance with the changes of the request.
- **SQL**: With Spring `JdbcClient`, always use named parameters (`:name` in the SQL with `.param("name", value)`),
  never positional `?` parameters.

# Pull requests and issues

- **Keep descriptions short**: Describe what changes and why, and what is not obvious from the code (a design choice,
  a known limitation, behavior of an external service). Don't explain in detail what readable code already shows; the
  reviewer reads the code. The linked Jira issue is only readable by the team, so give the context needed to
  understand the change in a few sentences, but don't copy the issue.
- **Testing section**: Use plain bullets (not `- [ ]` task lists, which GitHub counts as tasks): which tests were added
  or changed and what they cover, and manual checks worth knowing. Don't mention that the build or tests were run
  locally, CI does that.
