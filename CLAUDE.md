# Zasady pracy w tym repozytorium

Fork aplikacji DeskClock na Androida, instalowany na tablecie Lenovo TB3-850M z Androidem 6.0 (API 23).

## 1. Język
- Odpowiadaj po polsku: w rozmowie, w opisach pull requestów i w komentarzach do zmian.

## 2. Gałęzie i pull requesty
- Każda zmiana powstaje w osobnej gałęzi utworzonej od `main`.
- Każda zmiana trafia do `main` wyłącznie przez pull request. Nie wypychaj commitów bezpośrednio do `main`.
- W opisie pull requesta wyjaśnij po polsku, co i dlaczego zostało zmienione.

## 3. Hasła, klucze i tokeny
- Nigdy nie zapisuj w kodzie, plikach konfiguracyjnych, workflow, dokumentacji ani w historii git haseł, kluczy prywatnych, plików keystore, certyfikatów z kluczem prywatnym ani tokenów (np. tokenów GitHub i kluczy API).
- **Jedyny wyjątek:** plik `app/debug.keystore`. Zawiera publiczny klucz debug o standardowych, powszechnie znanych danych:
  - hasło magazynu i klucza: `android`,
  - alias: `androiddebugkey`.

  Te dane są też wpisane w `app/build.gradle` (`signingConfigs.debug`). Klucz nie chroni niczego. Jego jedynym zadaniem jest to, żeby każdy APK zbudowany w GitHub Actions miał ten sam podpis i instalował się na tablecie jako aktualizacja. Nie używaj go do podpisywania wydań publicznych.
- Wyjątek obejmuje **tylko** plik `app/debug.keystore` i jego standardowe dane w `signingConfigs.debug`. Wszystkie inne klucze (w tym klucz release), hasła i tokeny nadal są zakazane. Jeśli kiedyś będą potrzebne, przekazuj je wyłącznie przez GitHub Secrets lub zmienne środowiskowe, nigdy w plikach repozytorium.
- `.gitignore` blokuje pliki `*.jks`, `*.keystore` i `*.p12`, z wyjątkiem `app/debug.keystore`. Nie usuwaj tej blokady.

## 4. Zgodność z Androidem 6
- Aplikacja musi się instalować i działać na Androidzie 6.0 (API 23).
- Nie podnoś `minSdk` powyżej 23 (obecnie 19).
- API nowszych niż 23 używaj tylko po sprawdzeniu `Build.VERSION.SDK_INT` w czasie działania albo przez klasy zgodności z AndroidX.
- Nie dodawaj bibliotek ani nie aktualizuj zależności do wersji, które wymagają `minSdk` wyższego niż 23.

## Budowanie
- Lokalnie: `./gradlew assembleDebug`. Wynik: `app/build/outputs/apk/debug/app-debug.apk`.
- GitHub Actions (`.github/workflows/build.yml`) buduje APK debug bez żadnych sekretów. Workflow uruchamia się po zmianach w `main` i ręcznie (`workflow_dispatch`). Gotowy APK można pobrać jako artefakt z zakładki Actions.
