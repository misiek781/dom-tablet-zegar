# Zasady pracy w tym repozytorium

Fork aplikacji DeskClock na Androida, instalowany na dwóch tabletach:

| Tablet | System | Rola | Skąd bierze APK |
|---|---|---|---|
| Samsung Galaxy Tab A9 | Android 16 (API 36), One UI 8 | główny zegar | GitHub Releases przez Obtainium |
| Lenovo TB3-850M | Android 6.0 (API 23) | drugi zegar | strona GitHub Releases w przeglądarce Opera |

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

  Te dane są też wpisane w `app/build.gradle` (`signingConfigs.debug`). Klucz nie chroni niczego. Jego jedynym zadaniem jest to, żeby każdy APK zbudowany w GitHub Actions miał ten sam podpis i instalował się na obu tabletach jako aktualizacja. Nie używaj go do podpisywania wydań publicznych.
- Wyjątek obejmuje **tylko** plik `app/debug.keystore` i jego standardowe dane w `signingConfigs.debug`. Wszystkie inne klucze (w tym klucz release), hasła i tokeny nadal są zakazane. Jeśli kiedyś będą potrzebne, przekazuj je wyłącznie przez GitHub Secrets lub zmienne środowiskowe, nigdy w plikach repozytorium.
- `.gitignore` blokuje pliki `*.jks`, `*.keystore` i `*.p12`, z wyjątkiem `app/debug.keystore`. Nie usuwaj tej blokady.

## 4. Zgodność z Androidem 6 i Androidem 13+
- Aplikacja musi się instalować i działać na obu tabletach: na Androidzie 6.0 (API 23) i na Androidzie 16 (API 36).
- Nie podnoś `minSdk` powyżej 23 (obecnie 19).
- API nowszych niż 23 używaj tylko po sprawdzeniu `Build.VERSION.SDK_INT` w czasie działania albo przez klasy zgodności z AndroidX.
- Nie dodawaj bibliotek ani nie aktualizuj zależności do wersji, które wymagają `minSdk` wyższego niż 23.
- Nowe funkcje mają działać także z ograniczeniami Androida 13 i nowszych. W szczególności:
  - Aplikacja nie pochodzi ze sklepu, więc Android 13+ może zablokować dostęp do powiadomień („Teraz gra”) do czasu, aż użytkownik zezwoli na ustawienia z ograniczeniami w informacjach o aplikacji. Funkcja wymagająca takiego dostępu musi bez niego nie psuć reszty aplikacji i jasno mówić, co włączyć.
  - Uprawnienia do zdjęć i multimediów są inne niż na Androidzie 6 (`READ_MEDIA_*` zamiast `READ_EXTERNAL_STORAGE`), a wysyłanie powiadomień wymaga zgody (`POST_NOTIFICATIONS`). Jeśli się da, używaj systemowych okien wyboru, które nie wymagają uprawnień.

## Budowanie
- Lokalnie: `./gradlew assembleDebug`. Wynik: `app/build/outputs/apk/debug/app-debug.apk`.
- GitHub Actions (`.github/workflows/build.yml`) buduje APK debug bez żadnych sekretów. Workflow uruchamia się po zmianach w `main` i ręcznie (`workflow_dispatch`). Gotowy APK można pobrać jako artefakt z zakładki Actions.
