# sykepenger-opprydding-dev

Sletter personer fra Spleis-databasen i dev, slik at testpersoner kan brukes på nytt. Appen kjører bare i dev.

## Integrasjoner

- **Mottar** `slett_person` fra rapiden.
- **Sletter** personen og meldingene om personen fra Spleis-databasen.
- **Sender** `person_slettet` på rapiden når personen er slettet.
