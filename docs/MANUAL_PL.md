# DeskClock — instrukcja obsługi

Instrukcja dotyczy bieżącej wersji aplikacji publikowanej w repozytorium `panZaba/DeskClock-releases`.

## Ekran główny

DeskClock pracuje w orientacji poziomej i wyświetla konfigurowalne pola: zegar, datę, kalendarz, ostrzeżenia IMGW, temperaturę, minimum/maksimum, prognozę, stan Wi‑Fi i czas odświeżenia, ciśnienie, dużą ikonę pogody oraz ikonę radia.

- Krótkie dotknięcie zegara zeruje cykl odświeżania do `n=1`. Pogoda zostanie pobrana po 10 sekundach, a ostrzeżenia IMGW bezpośrednio po niej.
- Długie przytrzymanie zegara otwiera **Ustawienia**.
- Długie przytrzymanie dowolnego innego widocznego pola otwiera edytor układu i od razu zaznacza to pole.
- Krótkie dotknięcie ikony radia otwiera panel radia.
- Krótkie dotknięcie ostrzeżenia otwiera jego szczegóły.
- Jeżeli pojawi się etykieta **Aktualizacja**, jej dotknięcie otwiera Ustawienia od razu w sekcji **Aktualizacje**.

### Cykl odświeżania

Od startu aplikacji DeskClock pracuje w cyklu 5-minutowym. Licznik przyjmuje kolejno `n=1`, `n=2`, `n=3`, a potem wraca do `n=1`.

- `+10 s` — pogoda i bezpośrednio po niej ostrzeżenia IMGW, tylko dla `n=1` (co 15 minut),
- `+90 s` — kalendarz w każdym cyklu,
- `+270 s` — sprawdzenie aktualizacji: kanał **Beta** w każdym cyklu, kanał **Stable** tylko dla `n=3`.

Odtwarzanie radia nie wstrzymuje harmonogramu. Operacje sieciowe są wykonywane poza głównym wątkiem, z niskim priorytetem.

## Edytor układu WYSIWYG

W edytorze można przesuwać pola, zmieniać ich rozmiar uchwytami w rogach, ukrywać je, ustawiać warstwy oraz wyrównanie poziome i pionowe.

- **Zapisz** zapisuje układ. Przed każdym zapisem DeskClock automatycznie kopiuje poprzedni zapisany układ do lokalnej historii.
- **Poprzednie układy** otwiera historię kopii. Wybrana kopia trafia najpierw do podglądu; użyj **Zapisz**, aby ją zachować.
- **Cofnij** cofa zmiany wykonane podczas bieżącej sesji edytora.
- **Domyślny** wczytuje domyślny układ właściwy dla urządzenia.
- **⚙ Ustawienia** otwiera pełne ustawienia aplikacji.

### Eksport i import

- **Eksportuj** zapisuje do pliku pozycje, rozmiary, widoczność, warstwy i wyrównanie pól.
- **Importuj** korzysta z systemowego okna wyboru pliku, więc plik może znajdować się lokalnie lub np. na Dysku Google.
- Plik nie zawiera ustawień pogody, radia, kalendarza ani innych danych aplikacji.
- Layouty są przypisane do kubełka proporcji **4:3**, **20:9** albo **inne**. Aplikacja blokuje import pliku z innego kubełka.

Plik wyeksportowany na urządzeniu docelowym może zostać umieszczony w `app/src/main/assets/` jako `default_layout.json` dla 20:9, `DeskClock-layout-4-3.json` dla 4:3 albo `DeskClock-layout-inne.json` dla pozostałych proporcji. Aplikacja wybiera właściwy plik dla świeżej instalacji i po użyciu polecenia **Domyślny**.

## Radio internetowe

Panel radia przewija się w całości razem z tytułem, adresem sterowania, kodem QR, regulacją głośności, przyciskiem Stop i kafelkami. Przycisk **✕** pozostaje nieruchomy.

- Dotknij kafelka stacji, aby rozpocząć lub zatrzymać jej odtwarzanie.
- Przytrzymaj kafelek i przeciągnij go na inny, aby zmienić kolejność.
- Mały **✕** na kafelku usuwa stację po potwierdzeniu.
- **Dodaj nową → Wyszukaj w katalogu** wyszukuje stację w Radio Browser także po krótkiej części nazwy, np. „Eska”. Po wybraniu stacji DeskClock pokazuje dostępne streamy; wybierz ten, który ma zostać sprawdzony i zapisany.
- **Dodaj nową → Wpisz stację ręcznie** pozwala podać nazwę i adres HTTP/HTTPS.

## Sterowanie radiem przez WWW

Jeżeli sterowanie sieciowe jest włączone, adres i kod QR są widoczne w panelu radia oraz w Ustawieniach. Otwórz adres `http://IP:port` na urządzeniu w tej samej sieci lokalnej.

Strona WWW pozwala:

- uruchamiać i zatrzymywać stacje,
- regulować głośność,
- zmieniać kolejność przeciąganiem albo przyciskami ↑/↓,
- wyszukiwać stacje, wyświetlać listę streamów i dodawać wybrany stream,
- dodawać stację przez ręczny URL.

Aplikacja i strona WWW korzystają z jednej wspólnej kolejności stacji.

## Pogoda, efekty i jasność

Pogoda jest pobierana z Open‑Meteo co 15 minut, zgodnie z lokalizacją i modelem wybranym w Ustawieniach. Godzina obok ikony odświeżania na ekranie głównym oznacza czas ostatniego udanego pobrania pogody. Ostrzeżenia IMGW korzystają z ustawionej lokalizacji TERYT i źródła danych IMGW‑PIB.

W **Ustawienia → Efekty** można niezależnie włączyć błyski burzy:

- w dzień,
- w nocy.

Pozostałe elementy burzy i logika rozpoznawania pogody nie zmieniają się.

## Aktualizacje OTA

W **Ustawienia → Aktualizacje** wybierz kanał:

- **Stable** — sprawdzanie przy `n=3`, czyli co 15 minut,
- **Beta** — sprawdzanie w każdym cyklu, czyli co 5 minut.

Sprawdzanie automatyczne i ręczne pobiera tylko mały plik z informacją o wersji. APK nie jest pobierane w tle — pobieranie rozpoczyna się dopiero po dotknięciu opcji instalacji i potwierdzeniu przez użytkownika. Przed uruchomieniem instalatora aplikacja weryfikuje sumę SHA‑256.

## Instrukcja i „Co nowego”

- Po pierwszym uruchomieniu świeżej instalacji pojawia się ta instrukcja.
- Instrukcję można ponownie otworzyć w **Ustawienia → Instrukcja obsługi**.
- Po pierwszym uruchomieniu nowej wersji pojawia się okno **Co nowego**, tylko raz dla danego numeru wersji.
- Treść obu okien jest pobierana z publicznego repozytorium wydań. Brak internetu nie blokuje startu — aplikacja ma krótką treść awaryjną.

## Diagnostyka

W **Ustawienia → System → Diagnostyka** znajdują się informacje o wersji, urządzeniu, sieci, pogodzie, kalendarzu, czujnikach i ostatnich błędach. W razie problemów z pogodą, radiem lub OTA zacznij od tego ekranu.
