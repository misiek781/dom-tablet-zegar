# DeskClock

Zegar biurkowy z pogodą i radiem internetowym dla Androida, zrobiony z myślą o starym tablecie, który ma jeszcze posłużyć na biurku.

![DeskClock](DeskClock.png)

Projekt hobbystyczny, tworzony dla siebie i znajomych. Większość kodu powstała w rozmowach z AI. Nie jest to produkt komercyjny.

## Pobieranie

APK można pobrać ze strony wydań tego repozytorium:
**https://github.com/misiek781/dom-tablet-zegar/releases**

Aplikacja sama nie sprawdza ani nie pobiera aktualizacji. Instrukcja i lista zmian są wbudowane w APK.

## Co potrafi

- zegar, pogoda i wydarzenia z kalendarza
- ramka na zdjęcia: pokaz do 300 zdjęć z folderu wybranego na tablecie, zmiana co 3–30 minut
- efekty pogodowe, w tym burza, którą można osobno wyłączyć w dzień i w nocy
- ostrzeżenia meteorologiczne IMGW
- radio internetowe z katalogiem stacji, wyłącznikiem czasowym, korektorem i tytułem utworu (RDS), sterowane z telefonu przez przeglądarkę (adres `IP:port`, kod QR)
- pasek skrótów na dole ekranu: przycisk „Pulpit” i do 4 wybranych aplikacji
- dwa style ekranu: „Klasyczny” i „Panorama” z krajobrazem, który zmienia się ze słońcem i księżycem
- edytor układu WYSIWYG: przesuwanie i skalowanie pól na ekranie, automatyczna kopia poprzedniego układu przy każdym zapisie
- eksport i import układu, osobno dla proporcji ekranu 4:3, 20:9 i innych
- instrukcja przy pierwszym uruchomieniu i okno „Co nowego" po każdej aktualizacji

Minimalna wersja Androida: 4.4 (API 19). Najlepiej sprawdzone na Androidzie 7.1.2 (tablet) i na nowszych (telefon).

## Uprawnienia

| Uprawnienie | Po co |
|---|---|
| Internet, stan sieci | pogoda, ostrzeżenia, katalog stacji |
| Wi-Fi (stan, zmiana) | nazwa sieci na ekranie, ponowne połączenie po utracie Wi-Fi (Android 4.4–9) |
| Lokalizacja | pogoda w trybie „automatycznie", odczyt nazwy Wi-Fi |
| Kalendarz (odczyt), ustawienia synchronizacji | wydarzenia na ekranie, odświeżenie synchronizacji |
| Autostart | powrót zegara po restarcie urządzenia |
| Blokada usypiania | stabilne Wi-Fi podczas grania radia |
| Ustawienia dźwięku | korektor radia (bez pytania użytkownika) |
| Bluetooth | obecnie tylko diagnostyka (sprawdzenie BLE) |

Aplikacja nie prosi o dostęp do mikrofonu, aparatu, kontaktów ani zdjęć. Ramka na zdjęcia widzi tylko folder, który wskażesz w systemowym oknie, i nigdzie zdjęć nie wysyła.

## Sterowanie radiem przez WWW

Gdy opcja jest włączona, aplikacja udostępnia w sieci lokalnej prostą stronę sterowania radiem. **Strona nie ma PIN-u**, więc każdy w tej samej sieci Wi-Fi może zmienić stację. Opcję wyłączysz w ustawieniach („Sterowanie radiem z sieci"). Nie używaj jej w sieciach, którym nie ufasz.

## Źródła danych

- **Open-Meteo** – pogoda ([open-meteo.com](https://open-meteo.com), licencja danych CC BY 4.0)
- **IMGW-PIB** – ostrzeżenia meteorologiczne ([danepubliczne.imgw.pl](https://danepubliczne.imgw.pl)). Dane są bezpłatne do użytku prywatnego, użycie komercyjne wymaga umowy z IMGW-PIB. Źródło należy zawsze wskazywać.
- **Radio Browser** – katalog stacji radiowych ([radio-browser.info](https://www.radio-browser.info))

## Ikony i czcionki

- **Meteocons** – zestaw ikon pogody w stylu Fill, autor: Bas Milius ([github.com/basmilius/meteocons](https://github.com/basmilius/meteocons)), licencja MIT
- **Lottie** – biblioteka odtwarzająca animacje tych ikon, autor: Airbnb ([github.com/airbnb/lottie-android](https://github.com/airbnb/lottie-android)), licencja Apache 2.0
- **Space Grotesk** – cyfry stylu Panorama (odmiana Light), autorzy: The Space Grotesk Project Authors ([github.com/floriankarsten/space-grotesk](https://github.com/floriankarsten/space-grotesk)), licencja SIL OFL 1.1
- **Inter** – napisy stylu Panorama (odmiana Regular), autorzy: The Inter Project Authors ([github.com/rsms/inter](https://github.com/rsms/inter)), licencja SIL OFL 1.1

Ikony i animacje są wbudowane w APK. Teksty licencji są w `app/src/main/assets/licenses/`.

Dla czcionki STIX obowiązuje licencja SIL OFL, jej tekst jest w `app/src/main/assets/licenses/`.

## Uwagi

- Aplikacja jest udostępniana w stanie „tak jak jest", bez gwarancji.
- **Autor nie odpowiada za wypalone ekrany AMOLED.** Stały, jasny obraz przez całą dobę może uszkodzić taki ekran.
- Zasilanie tabletu na stałe i wyjmowanie baterii to osobiste rozwiązanie autora. Robisz to na własną odpowiedzialność.

## Budowanie

Projekt buduje się przez GitHub Actions (`.github/workflows/build.yml`) bez żadnych sekretów. APK jest podpisany publicznym kluczem debug z `app/debug.keystore`, więc kolejne wersje instalują się jako aktualizacja. Lokalnie: `./gradlew assembleDebug` (potrzebny Gradle 8.9 i Android SDK).

Po każdej zmianie `.github/workflows/smoke-test.yml` uruchamia aplikację na emulatorze z Androidem 6 (API 23) i z najnowszym dostępnym Androidem. Test kończy się błędem, gdy aplikacja się wywróci; logcat jest w artefaktach przebiegu. Artefakty `panorama-zrzuty-api-…` zawierają zrzuty stylu Panorama dla czterech pór dnia.

## Podziękowania ;)

Jeżeli Ci się podobało, to zapraszam tutaj: [buycoffee.to](https://buycoffee.to/panzaba) ale bez ciśnienia. Możesz też kupić kwiatki żonie, albo czekoladę dziecku, też będzie ok ;)

## Licencja

[MIT](LICENSE)
