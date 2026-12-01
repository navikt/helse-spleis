# Spleis
![Bygg og deploy app](https://github.com/navikt/helse-spleis/workflows/Bygg%20og%20deploy%20app/badge.svg)
![Bygg og deploy api](https://github.com/navikt/helse-spleis/workflows/Bygg%20og%20deploy%20api/badge.svg)

## Hva appen gjør

Spleis er kjernen i saksbehandlingen av sykepenger. Appen tar imot søknader og opplysninger fra arbeidsgivere for en person, og setter dem sammen til vedtaksperioder. For hver periode henter Spleis opplysningene den trenger, vurderer vilkårene, beregner sykepengene og lager utbetalingen. Perioden går så til godkjenning, enten automatisk eller hos en saksbehandler i Speil, før utbetalingen sendes til Oppdrag.

Spleis lagrer hver person som ett JSON-dokument i en egen Postgres-database, og behandler alle meldinger om samme person i rekkefølge.

## Apper

| App | Modul | Hva den gjør |
|---|---|---|
| spleis | [sykepenger-mediators](sykepenger-mediators) | Behandler meldingene om personene på rapiden |
| spleis-api | [sykepenger-api](sykepenger-api) | HTTP-API som gir personbildet til Speil og andre apper |
| spleis-avstemming, spleis-gc, spleis-migrate | [jobs](jobs/README.md) | Jobber som avstemmer personene hver natt, rydder i databasen, migrerer personer og kjører feriepenger |
| spleis-opprydding-dev | [sykepenger-opprydding-dev](sykepenger-opprydding-dev/README.md) | Sletter testpersoner i dev |

Selve modellen ligger i [sykepenger-model](sykepenger-model), med reglene for blant annet [utbetaling](sykepenger-utbetaling/README.md), økonomi og [tid og perioder](sykepenger-primitiver/README.md) i egne moduler. Modulene som slutter på `-dto` og `sykepenger-serde` lagrer og henter personene fra databasen.

## Integrasjoner

- **Mottar** søknader og opplysninger fra arbeidsgivere fra rapiden, i praksis fra Spedisjon.
- **Mottar** overstyringer, skjønnsfastsettelser og annulleringer fra saksbehandlerne via Spesialist, og påminnelser fra Spock.
- **Henter** opplysninger ved å sende behov på rapiden, for eksempel om inntekter, andre ytelser, medlemskap og historikk i Infotrygd. Svarene kommer fra blant annet Sparkel-appene og sp-appene, samlet av Behovsakkumulator.
- **Sender** perioder til godkjenning hos Spesialist, og utbetalinger og simuleringer til Spenn, som sender dem videre til Oppdrag.
- **Sender** hendelser om vedtaksperioder, behandlinger, vedtak og utbetalinger på rapiden. Blant annet Spesialist, Spre, Sporbar og Sporing bruker dem.
- **Sender** subsumsjoner, altså hvilke lovregler som er brukt og med hvilket resultat, på topicen `tbd.subsumsjon.v1`. spre-subsumsjon sender dem videre til etterlevelsestrømmen.
- **Svarer** gjennom spleis-api på oppslag fra blant annet Speil, Spesialist, Spanner, Sporbar, Spøkelse og sp-appene. spleis-api henter pølsene til Speil fra Spekemat.

Repoet eier også Kafka-topicene rapiden, `tbd.subsumsjon.v1` og `tbd.teknisk.v1`. Feriepengejobben sender behovene sine på `tbd.teknisk.v1`.

## Regler

### Dagturnering:

https://github.com/navikt/helse-spleis/blob/main/sykepenger-model/src/main/resources/dagturnering.csv

### Maksdatoberegning

#### 26-ukers opphold

Vi regner ikke forbrukte dager som ligger _før_ et opphold i sykepengeutbetalinger på 26 uker eller mer.

#### Tre-års vindu

Vi skal ikke regne forbrukte dager som er eldre enn tre år, regnet fra skjæringstidspunktet. Det betyr at om en bruker
er sykmeldt fra og med 1.mai 2026 og har tidligere fått utbetalt sykepenger 30. april 2023 og 1. mai 2023, så skal
_bare_ 1. mai 2023 regnes som forbrukte dager, og
ikke 30. april 2023.

Dette forutsetter at det ikke er noen 26 ukers opphold i sykepengeutbetalinger mellom 30. april 2023 og 1. mai 2026.

## Personoppslag

`sykepenger-api` gir personbildet gjennom `POST /api/person`. Typene i svaret ligger i modulen `sykepenger-api-rest`.

## Migrere JSON til siste skjema

JSON-migrering skjer hver gang vi henter opp en person, men noen ganger er det greit å kunne bumpe alle personer samtidig.
Da kan vi anvende `spleis-migrate`, en enkel k8s job.

En fullskala migrering tar omtrent 2 timer for spleis å gjennomføre.

## Oppgradering av gradle wrapper
Finn nyeste versjon av gradle her: https://gradle.org/releases/

```./gradlew wrapper --gradle-version $gradleVersjon```

## Testdatabase

Testene bruker `TestDatabase` fra [sykepenger-libs](https://github.com/navikt/sykepenger-libs/tree/main/postgres).
Den starter en Postgres-testcontainer, med mindre `TEST_POSTGRES_JDBC_URL` er satt. Da oppretter den en egen database
på den serveren i stedet, og testene trenger ikke Docker. Det er nyttig i sandkassen til en kodeagent, som `cplt`.

```sh
docker run -d --rm --name test-postgres -e POSTGRES_PASSWORD=test -p 5432:5432 postgres:17-alpine
TEST_POSTGRES_JDBC_URL='jdbc:postgresql://localhost:5432/postgres?user=postgres&password=test' ./gradlew test
```

## Hvorfor Spleis?

Da ytelsen sykepenger skulle automatiseres, ble det tidlig laget en skisse over tjenester som skulle inngå i dette arbeidet. Vi så for oss tre tjenester som tok imot relevante dokumenter (sykmelding, søknad, og inntektsmelding), én tjeneste som skulle spleise disse sammen til en sak, og én tjeneste som skulle behandle saken.

De tre første tjenesten rakk aldri bli navngitt.

Tjenesten som skulle behandle saken ble kalt Spa.

Tjenesten som skulle spleise dokumentene sammen til en sak ble kalt **Spleis**.

Det ble relativt fort klart at vi ikke kunne regne med en så enkel flyt som 1. Dokumenter inn, 2. Sammenstill data, 3. Behandle sak, så Spleis endte opp med å gjøre brorparten av saksbehandlingen, Spa ble aldri laget, og dokument-inntaket er i stor grad håndtert av andre team.

## Linting

Lintet med hjelp av editorconfig er brukt gjennomgående i hele repoet for kotlinfiler. For å slå det på så gjør følgende
1. `Cmd + ,`
2. Trykk på `Code style`
3. Marker `Enable editorconfig support` 

Valgfritt, men lurt er å også bare linte de steder man varit inom. 
1. `Cmd + ,`
2. Trykk på `Tools`
3. Velg `Actions on save`
4. Marker `Reformat code`
5. Hvis ønskelig endre fra whole file til changed lines for `Reformat code`
6. Klikk på `Configure autosave options...` lengst ned i fila, eller gå til `Appearance & Behavior -> System Settings` 
7. Marker alle alternativ under `Autosave` og endre default tiden for autosave vid idle til 60s. 

## Henvendelser
Spørsmål knyttet til koden eller prosjektet kan stilles som issues her på GitHub.

### For NAV-ansatte
Interne henvendelser kan sendes via Slack i kanalen ![#sykepenger-værsågod](https://nav-it.slack.com/archives/C019637N90X).

### For Øvrige 
Eksterne henvendelser kan sendes via E-post til tbd(at)nav.no
