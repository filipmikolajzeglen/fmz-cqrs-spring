# FMZ CQRS Spring

The `fmz-cqrs-spring` library provides seamless integration of the CQRS (Command Query Responsibility Segregation) pattern with Spring Framework applications.

## Features

- Automatic registration of a Dispatcher supporting CommandExecutor and QueryPerformer
- Support for logging and transactional interceptors (Spring Transactional)
- Simple integration with Spring Boot applications

## Installation

Add the dependency to your `pom.xml`:

```xml
<dependency>
  <groupId>com.filipmikolajzeglen.cqrs</groupId>
  <artifactId>fmz-cqrs-spring</artifactId>
  <version>1.0.10-SNAPSHOT</version>
</dependency>
```

This development version uses local snapshots. Install the matching FMZ modules locally before building a consumer.

## Important for GitHub Packages

To fetch dependencies from GitHub Packages, you **must** add the following to your `pom.xml`:

```xml
<repositories>
  <repository>
    <id>github</id>
    <url>https://maven.pkg.github.com/filipmikolajzeglen</url>
  </repository>
</repositories>
```

And for **Gradle** (in your `build.gradle`):

```groovy
repositories {
    maven {
        url = uri("https://maven.pkg.github.com/filipmikolajzeglen")
        credentials {
            username = project.findProperty("gpr.userA") ?: System.getenv("USERNAME_GITHUB")
            password = project.findProperty("gpr.key") ?: System.getenv("TOKEN_GITHUB")
        }
    }
}
```

Without this, Maven or Gradle will not be able to download dependencies from the GitHub repository.

## Quick Start

1. Annotate your main application class or configuration class with `@EnableCqrs`:

```java
@SpringBootApplication
@EnableCqrs
public class MyApplication {
    public static void main(String[] args) {
        SpringApplication.run(MyApplication.class, args);
    }
}
```

2. Implement `CommandExecutor.execute` for commands and `QueryPerformer.perform` for queries using the interfaces from `fmz-cqrs-core`.

## Runtime configuration

Use `fmz-cqrs-core:2.0.5-SNAPSHOT` and matching persistence artifacts. The dispatcher can run without a database.
When a `PlatformTransactionManager` bean is present the container supplies transactional interceptors.
Commands open or join a write transaction. Standalone queries request a read-only transaction.
A nested query joins the calling command. Add application interceptors as `CommandInterceptor` or
`QueryInterceptor` beans and specify their order in the container.

Add `fmz-cqrs-persistence:2.0.5-SNAPSHOT` and the JPA starter for persistence support. With `@EnableCqrs`,
an `EntityManager` or a Spring-managed `EntityManagerFactory` enables the four database executors and performers,
including `DatabaseQueryPerformer` for both full entities and `select(...).build()` reads.
The optional `.into(...)` and `.asTuple()` forms use `DatabaseProjectionQueryPerformer`. The factory supplies a shared
transaction-bound proxy. Spring AOP proxies are invoked through their managed instances.

## DTO assemblers

With [fmz-assemblers](https://github.com/filipmikolajzeglen/fmz-assemblers) on the application classpath,
use `@Component` for the input `QueryAssembler` or `CommandAssembler` and its result assembler.
The dispatcher discovers the input assembler through the executor or performer interface. Register a single
binding for the public DTO. An internal `AutonomousQuery` or `AutonomousCommand` needs no additional bean.

## Input and Choice in Spring

Install `com.filipmikolajzeglen:fmz-values:1.0.0-SNAPSHOT` before building locally. With Jackson 2 available, `@EnableCqrs` contributes a single `FmzValuesModule` bean unless the application already supplies one. Spring Boot registers it with its auto-configured `ObjectMapper`. For a manually constructed mapper, call `mapper.registerModule(module)`. The dispatcher also runs without Jackson.

Initialize omitted DTO properties to `Input.omitted()` or `Choice.useDefault()`. JSON `{}` represents an empty wrapper, `{"value":null}` represents explicit null, and `{"value":false}` represents false. Use a required wrapper to reject a bare null property. See [Spring integration tests](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringValuesSpec.groovy).

## Operation validation and domain JSON

With `@EnableCqrs` and a `jakarta.validation.Validator` bean (for example via Spring Boot validation auto-configuration), FMZ adds one `ValidationInterceptor` for commands and queries before the FMZ transaction interceptor. A constraint failure raises `ConstraintViolationException`. Without a validator the dispatcher keeps working without this check. Providing your own `ValidationInterceptor` replaces the default.

Declare a `com.filipmikolajzeglen.values.ScalarCodec` bean per domain type exposed as a single JSON value. The default Jackson module collects all of them. When supplying your own `FmzValuesModule`, call `addValue` on that instance before registering it.

```java
@Bean
ScalarCodec<Minutes, Integer> minutesCodec() {
    return ScalarCodec.of(Minutes.class, Integer.class, Minutes::value, Minutes::new);
}
```

The JSON value is `15`, or `{"value":15}` inside `Input<Minutes>`. The reader calls the domain constructor and rejects quoted or fractional numbers. See [validation tests](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringValidationSpec.groovy).

## Documentation

- **@EnableCqrs** – annotation enabling CQRS integration in a Spring application.
- **SpringDispatcherConfiguration** – configuration registering the Dispatcher and interceptors.
- **SpringTransactionalCommandInterceptor** – transactional support for commands.
- **SpringTransactionalQueryInterceptor** – transactional (read-only) support for queries.
