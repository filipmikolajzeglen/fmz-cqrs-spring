# FMZ CQRS Spring

[English](README.md) · **Polski**

Wstrzyknij `Dispatcher`, aby wykonywać komendy i zapytania. Adapter odnajduje beany `CommandExecutor` i `QueryPerformer` oraz dodaje logowanie. Walidacja, transakcje i dostęp do bazy zależą od beanów dostępnych w aplikacji.

## Instalacja

```xml
<dependency>
  <groupId>com.filipmikolajzeglen.cqrs</groupId>
  <artifactId>fmz-cqrs-spring</artifactId>
  <version>1.0.10-SNAPSHOT</version>
</dependency>
```

Użyj Javy 21 i `com.filipmikolajzeglen:fmz-parent:2.0.4`. Przy lokalnych wersjach SNAPSHOT zainstaluj najpierw zależności przez `mvn clean install`. Jeśli korzystasz z GitHub Packages, skonfiguruj dane dostępowe poza projektem. W adresie wskaż właściciela i repozytorium publikujące pakiet. Poniższe przykłady pokazują konfigurację Mavena i Gradle.

```xml
<repositories>
  <repository>
    <id>github</id>
    <url>https://maven.pkg.github.com/filipmikolajzeglen/fmz-cqrs-spring</url>
  </repository>
</repositories>
```

```groovy
repositories {
    maven {
        url = uri("https://maven.pkg.github.com/filipmikolajzeglen/fmz-cqrs-spring")
        credentials {
            username = project.findProperty("gpr.user") ?: System.getenv("USERNAME_GITHUB")
            password = project.findProperty("gpr.key") ?: System.getenv("TOKEN_GITHUB")
        }
    }
}
```

Przed zbudowaniem adaptera zainstaluj `com.filipmikolajzeglen:fmz-values:1.0.0-SNAPSHOT` oraz core i persistence (`2.0.5-SNAPSHOT`). Dispatcher działa również bez bazy.

## Rejestracja operacji

```java
@SpringBootApplication
@EnableCqrs
public class MyApplication {
    public static void main(String[] args) {
        SpringApplication.run(MyApplication.class, args);
    }
}
```

Oznacz executor lub performer przez `@Component`. Dla komend zaimplementuj `execute`, a dla zapytań `perform`. Operacja autonomiczna zawiera własną metodę. Przy korzystaniu z [fmz-assemblers](https://github.com/filipmikolajzeglen/fmz-assemblers) zarejestruj `QueryAssembler` lub `CommandAssembler` i wstrzyknij assembler wyniku. Assembler wejścia jest publicznym performerem lub executorem. Wystarczy jedno powiązanie na DTO.

```java
var first = dispatcher.perform(query, ResultStrategy.cursor(20));
if (first.hasNext()) {
    var next = dispatcher.perform(query, ResultStrategy.cursor(20, first.getNextCursor()));
    if (next.hasPrevious()) {
        var back = dispatcher.perform(query, ResultStrategy.cursor(20, next.getPreviousCursor()));
    }
}
```

## Transakcje i JPA

Bean `PlatformTransactionManager` włącza oba interceptory transakcyjne. Komenda rozpoczyna transakcję zapisu lub dołącza do trwającej. Samodzielne zapytanie żąda trybu tylko do odczytu. Zapytanie zagnieżdżone korzysta z transakcji wywołującej komendy. Każde wywołanie przechodzi przez interceptory. Awaria zewnętrznej komendy może więc wycofać zmiany operacji wewnętrznych. Bez menedżera FMZ nie otwiera transakcji. Rejestruj własne beany `CommandInterceptor` lub `QueryInterceptor` z określoną kolejnością.

Dodaj `fmz-cqrs-persistence:2.0.5-SNAPSHOT` i starter JPA. `@EnableCqrs` korzysta z `EntityManager` lub zarządzanej przez Spring fabryki `EntityManagerFactory`. W drugim przypadku współdzielone proxy odnajduje menedżera powiązanego z transakcją. Wywołania przechodzą przez zarządzane proxy Spring AOP.


Adapter rejestruje executory dla `DatabaseCommand` i `DatabaseSuperCommand`. `DatabaseQueryPerformer` pobiera pełne encje lub kolumny wybrane przez `select(...).build()`. `DatabaseProjectionQueryPerformer` obsługuje `into(...)` i `asTuple()`. Oba performery obsługują poprzednią i następną stronę kursorową.

### Wymaganie transakcji dla komend JPA

Jeśli aplikacja zapisuje dane przez JPA, dodaj tę właściwość do `application.properties`.

```properties
fmz.cqrs.jpa.require-transactions=true
```

Przy starcie FMZ wywołuje zarządzany przez kontener interceptor transakcyjny komend i sprawdza `EntityManager.isJoinedToTransaction()` bez zapisu danych. Start kończy się błędem, jeśli brakuje interceptora, framework nie może wybrać beana `PlatformTransactionManager` lub `EntityManager` nie dołącza do transakcji. Przy wielu menedżerach wybierz jako domyślny ten, który obsługuje jednostkę trwałości używaną przez FMZ. Kontrola jest domyślnie wyłączona i działa tylko przy aktywnym module JPA w FMZ. Zobacz [SpringJpaTransactionCheckSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringJpaTransactionCheckSpec.groovy).

Zapytanie nie może uruchomić komendy nawet przez wstrzyknięty `Dispatcher` ani wewnątrz transakcji zapisu. FMZ zgłasza `CommandInQueryException` przed uruchomieniem interceptorów komendy. Ta zasada zawsze obowiązuje dla synchronicznych wywołań FMZ na tym samym wątku, niezależnie od ustawienia JPA.

### Co się stanie, gdy zewnętrzna komenda przechwyci wyjątek?

Interceptor komend FMZ używa `@Transactional(rollbackFor = Exception.class)`. W Springu także wyjątki kontrolowane (`checked`) wychodzące z komendy powodują teraz wycofanie transakcji. Zagnieżdżone komendy współdzielą transakcję zapisu. Gdy komenda wewnętrzna zgłosi wyjątek, a zewnętrzna go przechwyci, o wyniku decyduje zakończenie `dispatcher.execute(outerCommand)`.

- Jeżeli komenda zewnętrzna zwróci wynik, a transakcja ma status `rollback-only`, FMZ przed zatwierdzeniem zgłosi `com.filipmikolajzeglen.cqrs.core.CommandRollbackException`. Metoda `getCause()` zachowuje pierwszy błąd komendy wewnętrznej. Zapisy wykonane przed przechwyceniem wyjątku i po nim zostaną wycofane razem.
- Jeśli zewnętrzna komenda rzuci wyjątek, trafi on do wywołującego. Sam błąd walidacji przed wejściem do interceptora transakcyjnego komendy wewnętrznej nie oznacza transakcji do wycofania. Błędy wykryte dopiero przy zatwierdzeniu zachowują typ nadany przez framework.

Obsłuż błąd poza transakcją. FMZ nie otwiera osobnej transakcji dla każdej zagnieżdżonej komendy. Reguła działa niezależnie od kontroli JPA przy starcie. Testy [SpringTransactionsSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringTransactionsSpec.groovy) na H2 sprawdzają wycofanie zapisów, pierwotną przyczynę, trzy poziomy zagnieżdżenia i kolejny niezależny zapis.

[SpringBootJpaSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringBootJpaSpec.groovy) sprawdza także konkurencyjny zapis na drugim połączeniu. Hibernate wykrywa nieaktualną wartość `@Version` przy zatwierdzeniu, a Spring zgłasza `OptimisticLockingFailureException`.

### Wysyłka powiadomienia po zatwierdzeniu

```java
var id = saved.getId();
context.afterCommit(() -> notifications.send(id));
```

W komendzie transakcyjnej wywołania `context.afterCommit(action)`, `dispatcher.afterCommit(action)` oraz `register(action)` na wstrzykniętym beanie `AfterCommit` korzystają z `TransactionSynchronizationManager.registerSynchronization`. Akcja z komendy wewnętrznej czeka na zatwierdzenie transakcji, także otwartej poza dispatcherem. Po wycofaniu lub błędzie zatwierdzenia nie wykona się. Rejestracja z zapytania, poza komendą albo w transakcji tylko do odczytu powoduje `IllegalStateException`.

Akcje wykonują się synchronicznie w kolejności rejestracji. Jeśli akcja zgłosi wyjątek, kod zatwierdzający transakcję otrzyma `AfterCommitException`, a dalsze akcje zostaną pominięte. Zapis w bazie już się powiódł. Unikaj ponawiania całej komendy. Kolejny zapis wymaga osobnej transakcji. Jeśli dostarczenie wiadomości musi przetrwać awarię procesu, zastosuj transactional outbox. Testy [SpringTransactionsSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringTransactionsSpec.groovy) sprawdzają widoczność zapisu z drugiego połączenia, zatwierdzenie i wycofanie.

## Walidacja i JSON

Bean `jakarta.validation.Validator` włącza jeden `ValidationInterceptor` przed interceptorami transakcyjnymi FMZ. Naruszenie reguły powoduje `ConstraintViolationException`. Własny interceptor tego typu zastępuje domyślny. Bez walidatora dispatcher pomija ten krok. Testy wykorzystują Hibernate Validator i ekstraktory wartości FMZ.

Gdy dostępny jest Jackson 2, `@EnableCqrs` tworzy jeden `FmzValuesModule`, o ile aplikacja nie dostarczy własnego. Spring Boot rejestruje go w automatycznie skonfigurowanym `ObjectMapper`. Dla własnego mappera wywołaj `mapper.registerModule(module)`. Dispatcher działa również bez Jacksona. Zdefiniuj bean `com.filipmikolajzeglen.values.ScalarCodec` dla każdego publicznego VO. Domyślny moduł zbiera te beany. Jeśli dostarczasz własny moduł, wywołaj `addValue` przed jego rejestracją.


```java
@Bean
ScalarCodec<Minutes, Integer> minutesCodec() {
    return ScalarCodec.of(Minutes.class, Integer.class, Minutes::value, Minutes::new);
}
```

Brakujące właściwości inicjalizuj przez `Input.omitted()` lub `Choice.useDefault()`. JSON `{}` oznacza pominięcie lub delegację, `{"value":null}` przekazuje null, a `{"value":false}` przekazuje false. Sam null oznacza brak kontenera. `Minutes` ma postać `15`, a `Input<Minutes>` postać `{"value":15}`. Liczby w cudzysłowie oraz ułamki są odrzucane.

## Testy

[SpringTransactionsSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringTransactionsSpec.groovy) · [SpringValidationSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringValidationSpec.groovy) · [SpringValuesSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringValuesSpec.groovy)
