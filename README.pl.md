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

## Kontekst wykonania

Spring rejestruje wspólny `ExecutionContextProvider` dla dispatchera i interceptora transakcji. Wstrzyknij go do singletonu jako `contexts` i wywołuj `contexts.current()` podczas obsługi operacji. Klucze i metadane pochodzą z pakietu `com.filipmikolajzeglen.cqrs.core`.

Pierwsze dwa fragmenty definiują klucze i uruchamiają komendę. Trzeci rejestruje lokalną akcję wewnątrz komendy transakcyjnej. `notifications` oznacza serwis powiadomień aplikacji.

```java
static final ContextKey<UUID> CORRELATION_ID = ContextKey.forAfterCommit("correlationId", UUID.class);
static final ContextKey<Locale> LOCALE = ContextKey.of("locale", Locale.class);
```

```java
var execution = ExecutionContext.empty().with(CORRELATION_ID, requestId).with(LOCALE, locale);
var result = dispatcher.withContext(execution).execute(command);
```

```java
context.afterCommit(() -> notifications.confirm(contexts.current().require(CORRELATION_ID)));
```

Wstrzyknięty dispatcher, zagnieżdżone zapytania i assemblery DTO korzystają z jednego zakresu na wątku. Użyj `context.with(LOCALE, Locale.ENGLISH).perform(query, strategy)`, aby tymczasowo zmienić język. Po zatwierdzeniu dostępny jest identyfikator korelacji z chwili rejestracji. Język pozostaje lokalny. Te same zasady dotyczą `dispatcher.afterCommit` i wstrzykniętego `AfterCommit`. Zewnętrzna transakcja może zatwierdzić się później. Wycofanie odrzuca akcje. Po błędzie wraca poprzedni zakres. Inne wątki mają oddzielne zakresy. Wymianą metadanych sterują osobne ustawienia Outboxa i Inboxa.

[API Core](https://github.com/filipmikolajzeglen/fmz-cqrs-core/blob/master/README.pl.md#kontekst-wykonania) · [SpringTransactionsSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringTransactionsSpec.groovy)

## MDC i polityki aplikacyjne

Dodaj te metody w klasie `@Configuration`. Oba beany są opcjonalne. `ExportQuery` i `ExportPermissions` to klasy aplikacji. Serwis uprawnień sprawdza aktualnie uwierzytelnionego użytkownika i może użyć identyfikatora korelacji do audytu.

```java
@Bean
MdcContext mdcContext()
{
   return MdcContext.of(CORRELATION_ID);
}

@Bean
ExecutionPolicy exportPolicy(ExportPermissions permissions)
{
   return ExecutionPolicy.forOperation(ExportQuery.class, (context, query) -> {
      var requestId = context.require(CORRELATION_ID);
      permissions.checkCurrentUser(query, requestId);
   });
}
```

- Jeden bean `MdcContext` wybiera pola logów. Do wzorca Logbacka dodaj `correlation=%X{correlationId}`. Brak wartości ukrywa pole na czas wywołania. FMZ przywraca poprzednie wartości po powrocie lub wyjątku. W akcji po zatwierdzeniu pojawią się tylko klucze oznaczone także `forAfterCommit`. Outbox i Inbox mają osobne ustawienia.
- Dispatcher uruchamia wszystkie beany `ExecutionPolicy` po wyborze kontekstu operacji, przed interceptorami. Pierwszy wyjątek przerywa wykonanie. Zagnieżdżone komendy, zapytania oraz DTO obsługiwane przez dispatcher przechodzą osobne sprawdzenie. Przy odbiorze przez Inbox reguły widzą kontekst wiadomości. Pozwól odmowie przerwać zewnętrzną transakcję, jeśli ma ona zostać wycofana.
- Sprawdzaj uprawnienia w zaufanym serwisie aplikacji. MDC, kontekst wywołującego i nagłówki Kafki nie potwierdzają uprawnień. Pomiń tokeny i dane logowania w MDC.

[Zasady w Core](https://github.com/filipmikolajzeglen/fmz-cqrs-core/blob/master/README.pl.md#mdc-i-polityki-aplikacyjne) · [SpringExecutionPolicySpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringExecutionPolicySpec.groovy)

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

## Transactional Outbox

Dla istniejącej tabeli uruchom [outbox-add-metadata.sql](https://github.com/filipmikolajzeglen/fmz-cqrs-persistence/blob/master/src/main/resources/fmz/outbox-add-metadata.sql) przed wdrożeniem nowego producenta lub procesu wysyłającego. Starsze wiadomości mają puste metadane.

1. Wykonaj [fmz/outbox.sql](https://github.com/filipmikolajzeglen/fmz-cqrs-persistence/blob/master/src/main/resources/fmz/outbox.sql) w tym samym schemacie co tabele biznesowe. Użyj jednej jednostki trwałości JPA z lokalnymi transakcjami (`RESOURCE_LOCAL`).
2. W komendzie wywołaj `context.execute(EnqueueMessageCommand.of("example-entity.created.v1", saved.getId().toString()))`. Zaimportuj `EnqueueMessageCommand` z `com.filipmikolajzeglen.cqrs.persistence.outbox`. Moduł JPA rejestruje executor tej komendy. Zapis wiadomości wykonaj w transakcji biznesowej, przed `afterCommit`.
3. Na instancji wysyłającej zarejestruj jeden bean nadawcy i ustaw `fmz.cqrs.outbox.enabled=true`. W przykładzie `NotificationClient` oznacza klienta Twojej usługi. Zakończ metodę po potwierdzeniu odbioru, przy błędzie zgłoś wyjątek, a UUID wykorzystaj do rozpoznawania duplikatów.

```java
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxMessage;
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxSender;

@Component
record NotificationSender(NotificationClient client) implements OutboxSender {
   @Override
   public void send(OutboxMessage message) throws Exception {
      client.sendAndWait(message.id(), message.topic(), message.payload(), message.metadata());
   }
}
```

Spring uruchamia wysyłkę przy starcie aplikacji i zatrzymuje ją przy zamykaniu. Przy wyłączonym odpytywaniu (domyślnie) producent nadal może zapisywać wiadomości. Odstęp między próbami po błędzie rośnie wykładniczo od sekundy do pięciu minut. Domyślnie liczba prób jest nieograniczona. Ustaw limit czasu wysyłki krótszy od okresu rezerwacji. Po awarii wiadomość może trafić do odbiorcy ponownie. Zobacz [ustawienia i wznawianie wysyłki](https://github.com/filipmikolajzeglen/fmz-cqrs-persistence/blob/master/README.pl.md#transactional-outbox) oraz [SpringOutboxSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringOutboxSpec.groovy).

### Eksport wybranych metadanych wykonania

W klasie `@Configuration` użyj klucza `CORRELATION_ID` z przykładu kontekstu wykonania. Bean wybiera klucze dla wszystkich tematów tego producenta. Bez tego beana eksport jest wyłączony.

```java
import com.filipmikolajzeglen.cqrs.persistence.outbox.OutboxContext;
```

```java
@Bean
OutboxContext outboxContext()
{
   return OutboxContext.of(CORRELATION_ID).withCausationId();
}
```

Zwykłe wiadomości i typowane zdarzenia zapisują wybrane wartości w transakcji biznesowej. `ContextKey.forAfterCommit` działa niezależnie od tego wyboru. Nadawca odczytuje tekst przez `message.metadata().get(CORRELATION_ID.name())`. Wartości może brakować. Ponowienia korzystają z zapisanych danych również po restarcie. Zobacz [obsługiwane typy, limity i zakres transportu](https://github.com/filipmikolajzeglen/fmz-cqrs-persistence/blob/master/README.pl.md#trwałe-metadane-wykonania).

## Transactional Inbox

Wykonaj [fmz/inbox.sql](https://github.com/filipmikolajzeglen/fmz-cqrs-persistence/blob/master/src/main/resources/fmz/inbox.sql) w bazie odbiorcy (PostgreSQL lub H2 z `MODE=PostgreSQL`). Integracja JPA udostępnia `ProcessInboxMessageCommandExecutor` także przy wyłączonej wysyłce z Outboxa. Gotową komendę możesz przekazać przez `dispatcher.execute(ProcessInboxMessageCommand.of("creation-log", message, command))`.

### Odtwarzanie metadanych dostawy

W klasie `@Configuration` zdefiniuj jedną konfigurację odbiorcy. Integracja JPA stosuje ją do typowanych zdarzeń i zwykłych komend Inboxa. Bez tego beana dostępne są tylko UUID wiadomości i lokalny identyfikator odbiorcy. Użyj klucza `CORRELATION_ID` z przykładu kontekstu wykonania.

```java
import com.filipmikolajzeglen.cqrs.persistence.inbox.InboxContext;
```

```java
@Bean
InboxContext inboxContext()
{
   return InboxContext.of(CORRELATION_ID, InboxContext.CAUSATION_ID);
}
```

W fabryce lub executorze odczytuj `contexts.current().find(CORRELATION_ID)` i `contexts.current().require(InboxContext.MESSAGE_ID)`. Każda dostawa otwiera własny zakres przed interceptorami. Po sukcesie, duplikacie lub błędzie wraca kontekst wywołującego. Dla zwykłej wiadomości przekaż całą kopertę. Wariant z samym UUID nie przenosi atrybutów.

`KafkaOutboxSender` wysyła zapisane wartości w `fmz-metadata`. `KafkaInbox.receive` sprawdza poprawność nagłówka. Przed aktualizacją sprawdź reguły eksportu dla oczekujących wiadomości. Z `withCausationId()` każda wiadomość potomna otrzymuje w `causationId` UUID bezpośredniego poprzednika. Zobacz [typy, limity i przykłady](https://github.com/filipmikolajzeglen/fmz-cqrs-persistence/blob/master/README.pl.md#kontekst-odebranej-wiadomości).

### Typowane zdarzenia

Przy obecności Jackson Databind FMZ korzysta z `ObjectMapper` aplikacji. Jeśli go brakuje, tworzy mapper z zarejestrowanych modułów Jacksona. Własny bean `EventCodec` ma pierwszeństwo. Subskrypcję zdefiniuj w klasie `@Configuration`. Kolejne fragmenty pokazują kontrakt, subskrypcję mapującą zdarzenie na Twoją komendę `LogCreationCommand`, publikację w komendzie nadawcy i osobne wywołanie u odbiorcy.

```java
import com.filipmikolajzeglen.cqrs.core.event.*;
import com.filipmikolajzeglen.cqrs.persistence.event.EventReceiveCommand;

@EventTopic("example.created.v1")
public record ExampleEntityCreatedEvent(long id) implements Event {}
```

```java
@Bean
EventSubscription<ExampleEntityCreatedEvent> creationLog() {
    return EventSubscription.of("creation-log", ExampleEntityCreatedEvent.class,
          event -> new LogCreationCommand(event.id()));
}
```

```java
UUID messageId = context.execute(EventPublishCommand.of(new ExampleEntityCreatedEvent(id)));
```

```java
var result = dispatcher.execute(EventReceiveCommand.of("creation-log", message));
```

Stosuj stały identyfikator odbiorcy we wszystkich replikach. Zapis odbioru i lokalne zmiany zatwierdzają się razem. Wyniki `PROCESSED` i `DUPLICATE` potwierdzaj brokerowi po zatwierdzeniu najbardziej zewnętrznej transakcji. Po błędzie wycofaj transakcję i ponów odbiór. Dla Kafki zarejestruj nadawcę `KafkaOutboxSender` i wywołaj `dispatcher.execute(KafkaInbox.receive("creation-log", record))` w konsumencie. Zobacz [konfigurację Kafki i obsługę offsetów](https://github.com/filipmikolajzeglen/fmz-cqrs-persistence/blob/master/README.pl.md#kafka).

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

[SpringTransactionsSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringTransactionsSpec.groovy) · [SpringValidationSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringValidationSpec.groovy) · [SpringValuesSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringValuesSpec.groovy) · [SpringOutboxSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringOutboxSpec.groovy) · [SpringInboxSpec](src/test/groovy/com/filipmikolajzeglen/cqrs/spring/SpringInboxSpec.groovy)

## Dostęp klientów do API

Do lokalnej kompilacji adaptera zainstaluj też kolejno `fmz-assemblers` i `fmz-security`. Zależność od `com.filipmikolajzeglen:fmz-security:1.0.0-SNAPSHOT` jest opcjonalna dla aplikacji. Dodaj ją do projektu korzystającego z autoryzacji. Przy `@EnableCqrs` zarejestruj jeden bean `ClientSettings`. Jego argumenty to ścieżka do YAML, `SecretSource` i wewnętrzna `ExecutionPolicy`.

```java
@Bean
ClientSettings clientSettings() {
   return new ClientSettings(Path.of("clients.yml"), source, internalPolicy);
}
```

Adapter wykrywa `@ApiOperation` na executorach, performerach i assemblerach, rejestruje `ClientSecurity` jako politykę dispatchera i udostępnia `ClientApi`. Bez beana ustawień pozostaje dotychczasowe działanie. W metodzie transportowej wstrzyknij `ClientApi`, przekazuj trasę rozpoznaną przez serwer i wywołuj synchronicznie `execute` lub `perform`. Nie rejestruj tej samej wewnętrznej reguły jako drugiej globalnej polityki odrzucającej DTO.

[FMZ Security](https://github.com/filipmikolajzeglen/fmz-security) / [Vault KV v2](https://github.com/filipmikolajzeglen/fmz-security-vault) / [ExampleEntity](https://github.com/filipmikolajzeglen/fmz-cqrs-example)
