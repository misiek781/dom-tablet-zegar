# DeskClock — instrukcja obsługi

Instrukcja dotyczy bieżącej wersji aplikacji i jest wbudowana w APK.

## Ekran główny

DeskClock pracuje w orientacji poziomej i wyświetla konfigurowalne pola: zegar, datę, kalendarz, ostrzeżenia IMGW, temperaturę, minimum/maksimum, prognozę, stan Wi‑Fi i czas odświeżenia, ciśnienie, dużą ikonę pogody oraz ikonę radia.

- Krótkie dotknięcie zegara zeruje cykl odświeżania do `n=1`. Pogoda zostanie pobrana po 10 sekundach, a ostrzeżenia IMGW bezpośrednio po niej.
- Długie przytrzymanie zegara otwiera **Ustawienia**.
- Długie przytrzymanie dowolnego innego widocznego pola otwiera edytor układu i od razu zaznacza to pole.
- Krótkie dotknięcie ikony radia otwiera panel radia.
- Krótkie dotknięcie ostrzeżenia otwiera jego szczegóły.

### Cykl odświeżania

Od startu aplikacji DeskClock pracuje w cyklu 5-minutowym. Licznik przyjmuje kolejno `n=1`, `n=2`, `n=3`, a potem wraca do `n=1`.

- `+10 s` — pogoda i bezpośrednio po niej ostrzeżenia IMGW, tylko dla `n=1` (co 15 minut),
- `+90 s` — kalendarz w każdym cyklu.

Odtwarzanie radia nie wstrzymuje harmonogramu. Operacje sieciowe są wykonywane poza głównym wątkiem, z niskim priorytetem.

## Styl ekranu: Klasyczny i Panorama

Styl wybierasz w **Ustawienia → Wygląd → Styl ekranu**. **Klasyczny** to dotychczasowy, w pełni konfigurowalny układ. **Panorama** ma stały układ, zaprojektowany pod szeroki ekran:

- **Zegar i data** po lewej. Dotknięcie odświeża pogodę po 10 sekundach, tak jak w stylu Klasycznym.
- **Pogoda** po prawej: miejscowość, temperatura, opis, temperatura odczuwalna oraz 4 najbliższe godziny z szansą opadów.
- **Pasek radia:** nazwa stacji i tytuł utworu. Dotknięcie tekstu otwiera panel radia, a okrągły przycisk zatrzymuje radio albo włącza ostatnio słuchaną stację.
- **Pasek sekcji** na dole: **Pogoda** (pełna prognoza, opis niżej), **Radio** (panel radia), **Ramka** (pełnoekranowy pokaz zdjęć, opis niżej), **Dom** (widżety innych aplikacji, opis niżej), **Budzik** (budziki w aplikacji zegara), wybrane skróty aplikacji i **Pulpit** (ikona siatki). Opcja **Pasek skrótów** wyłącza tylko skróty aplikacji; **Pulpit** jest zawsze (poza trybem ekranu startowego).
- Jeśli skróty nigdy nie były ustawiane (np. po przeniesieniu tabletu na inny profil użytkownika), a na tablecie są aplikacje **Hue** i **SmartThings**, Panorama sama wpisuje je jako **Skrót 1** i **Skrót 2**. Skrót wybrany albo usunięty w ustawieniach nie jest zmieniany.
- Gdy pozycji jest dużo, podpisy w pasku są nieco mniejsze, żeby się nie ucinały. Przy więcej niż 10 pozycjach pasek można przesuwać palcem w bok.
- Pasek sekcji jest **stale widoczny** także w Pogodzie, Ramce i Dom. Otwarta sekcja jest podświetlona na turkusowo; ponowne dotknięcie jej przycisku albo systemowy **Wstecz** wraca do Panoramy. Między sekcjami można przechodzić wprost.
- **Przytrzymanie palca** poza przyciskami otwiera ustawienia.

Główny ekran Panoramy nie pokazuje ostrzeżeń IMGW, kalendarza, kafelka „Teraz gra”, ciśnienia, nazwy Wi-Fi ani prognozy na kolejne dni; ostrzeżenia, ciśnienie i prognozę na 5 dni ma sekcja **Pogoda**. Edytor układu, kolory i czcionka dotyczą tylko stylu Klasycznego. Ich ustawienia zostają zapisane i wracają razem z nim.

### Tło Panoramy

W **Ustawienia → Tło** wybierzesz **Krajobraz** (domyślnie), **Ramkę na zdjęcia** albo **Obraz**. Zdjęcia są przyciemniane, żeby napisy były czytelne.

W **Krajobrazie** słońce i księżyc wędrują według wschodu i zachodu z prognozy pogody. Deszcz, śnieg, chmury, mgła i burza działają jak zwykle, a efekty „słońce” i „gwiazdy” są pominięte, bo krajobraz ma własne. Krajobraz można też włączyć w stylu Klasycznym.

**Dopasuj z rozmytym tłem** pokazuje całe zdjęcie, a puste boki wypełnia jego rozmytą kopią. Przydaje się przy zdjęciach pionowych.

## Pasek nawigacji i skróty

Obie funkcje są w **Ustawienia → Pasek nawigacji i skróty** i są domyślnie włączone.

- **Pokazuj pasek nawigacji** — paski systemowe są stale widoczne na zegarze i w edytorze układu. Po wyłączeniu zegar zajmuje cały ekran, a paski pojawiają się na chwilę po przesunięciu palcem od krawędzi.
- **Pasek skrótów** — mały rząd ikon na dole ekranu. Zegar jest wtedy odrobinę niższy, żeby pasek niczego nie zasłaniał.
  - **Pulpit** (ikona siatki) otwiera ekran startowy tabletu. W trybie ekranu startowego (launcher) przycisk jest ukryty, bo wracałby do zegara.
  - **Skrót 1–4** — dotknij pozycji i wybierz aplikację z listy. **Usuń skrót** zwalnia miejsce.
  - Gdy wybrana aplikacja została odinstalowana, dotknięcie skrótu pokazuje komunikat.

Przejście na pulpit lub do innej aplikacji zatrzymuje radio DeskClock, bo gra ono tylko przy widocznym zegarze.

## Ikona pogody

W **Ustawienia → Wygląd → Zestaw dużej ikony pogody** wybierzesz **Meteocons**, **Photo** albo **Klasyczne**. Ikony Meteocons (autor: Bas Milius, licencja MIT) są animowane i mają osobne wersje na dzień i noc. Przełącznik **Animacja ikony pogody** zatrzymuje ruch. Gdy tablet rysuje animację zbyt wolno, aplikacja sama pokazuje ikonę statyczną.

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
- **Dodaj nową → Wyszukaj w katalogu** pokazuje polskie stacje z Radio Browser i filtruje je podczas pisania. Lista jest zapisywana na 7 dni. Po wpisaniu co najmniej 3 znaków aplikacja szuka też na całym świecie. Gdy stacja ma kilka streamów, wybierz jeden z listy.
- **Dodaj nową → Wpisz stację ręcznie** pozwala podać nazwę i adres HTTP/HTTPS.
- **Bas** (0 do +3) i **Mowa** to korektor dźwięku. Włączenie jednego wyłącza drugi, a wybór jest zapamiętywany. Jeśli tablet nie ma systemowego korektora, przyciski są nieaktywne.
- **Wyłącz za** ustawia wyłącznik czasowy: kolejne dotknięcia wybierają 30, 60, 90 minut i wyłączenie. Działa, gdy radio gra; zatrzymanie radia go kasuje.

### RDS – tytuł utworu

Gdy gra radio, pole daty pokazuje na zmianę datę i tytuł utworu (długi tytuł się przewija). Jeśli stacja nie podaje tytułu, widać jej nazwę. Funkcję wyłączysz w **Ustawienia → Wygląd → RDS**. Kafelek **Teraz gra** działa niezależnie i pokazuje muzykę z innych aplikacji.

## Sterowanie radiem przez WWW

Jeżeli sterowanie sieciowe jest włączone, adres i kod QR są widoczne w panelu radia oraz w Ustawieniach. Otwórz adres `http://IP:port` na urządzeniu w tej samej sieci lokalnej.

Strona WWW pozwala:

- uruchamiać i zatrzymywać stacje,
- regulować głośność,
- zmieniać kolejność przeciąganiem albo przyciskami ↑/↓,
- wyszukiwać stacje, wyświetlać listę streamów i dodawać wybrany stream,
- dodawać stację przez ręczny URL.

Aplikacja i strona WWW korzystają z jednej wspólnej kolejności stacji.

### Sekcja Ramka

Przycisk **Ramka** w pasku sekcji Panoramy otwiera pełnoekranowy pokaz zdjęć z folderu ramki (ten sam folder, interwał i kolejność co w **Ustawienia → Tło**, opis w części „Ramka na zdjęcia”). Radio gra dalej, a nocne przyciemnianie, jasność i ochrona przed wypalaniem działają jak w Panoramie.

- **Jedno zdjęcie:** zdjęcie poziome wypełnia ekran, a pionowe widać w całości na jego rozmytej kopii. W lewym dolnym rogu jest zegar, data i temperatura, w prawym dolnym mały pasek radia, a w prawym górnym licznik, np. „3 / 24”.
- **Dwa zdjęcia:** gdy bieżące i następne zdjęcie są pionowe, stają obok siebie, a zegar z pogodą jest na karcie pośrodku. Licznik pokazuje wtedy np. „7–8 / 24”, a pokaz przesuwa się o dwa zdjęcia.
- **Dotknięcie ekranu** pokazuje u góry przyciski: **‹ Panorama** (powrót), poprzednie zdjęcie, wstrzymanie lub wznowienie pokazu, następne zdjęcie i **Układ: auto/jedno**. Chowają się po 5 sekundach bez dotyku.
- **Przesunięcie palcem** w lewo pokazuje następne zdjęcie, w prawo poprzednie. Systemowy przycisk **Wstecz** wraca do Panoramy.
- **Pasek radia:** dotknięcie tekstu otwiera panel radia, okrągły przycisk zatrzymuje albo włącza radio.
- Bez wybranego folderu albo bez zdjęć Ramka pokazuje komunikat „Wybierz folder ze zdjęciami” i przycisk **Ustawienia tła**.

W **Ustawienia → Tło** są dwie opcje sekcji Ramka (aktywne w stylu Panorama):

- **Układ sekcji Ramka:** **Automatyczny** (domyślnie; dwa pionowe obok siebie, gdy się da) albo **Zawsze jedno zdjęcie**. To samo przełącza przycisk **Układ** w Ramce.
- **Samoczynny powrót do Panoramy:** wyłączony (domyślnie), po 30 albo po 60 minutach bez dotyku.

Zdjęcia, licznik, zegar i pasek radia Ramki kończą się nad stałym paskiem sekcji.

### Sekcja Dom

Przycisk **Dom** (ikona domku) w pasku sekcji Panoramy otwiera planszę z widżetami innych aplikacji, np. **SmartThings** albo **Hue**. Na górze jest mały zegar (dotknięcie wraca do Panoramy), pogoda i przycisk **Edytuj**. Radio gra dalej, a nocne przyciemnianie, jasność i ochrona przed wypalaniem działają jak w Panoramie. Skróty do aplikacji Hue i SmartThings zostają w pasku sekcji obok.

Plansza ma 3 kolumny i 2 rzędy. Widżet zajmuje od 1 do 3 kolumn i 1 albo 2 rzędy.

**Dodawanie widżetu:**

1. Dotknij karty **Dodaj widżet** (z plusem).
2. Wybierz widżet z listy. Lista jest pogrupowana po aplikacjach; przy widżecie jest jego podgląd i proponowany rozmiar.
3. Przy pierwszym widżecie danej aplikacji Android pyta, czy DeskClock może tworzyć widżety i odczytywać ich dane. Zaznacz **Zawsze zezwalaj** (jeśli jest) i potwierdź **Utwórz** / **Zezwól**. Bez tej zgody widżetu nie da się dodać.
4. Jeśli widżet ma własne ustawienia (np. SmartThings pyta o urządzenie lub scenę, Hue o pokój lub strefę), otworzą się teraz. Anulowanie przerywa dodawanie.

**Edycja:** dotknij **Edytuj** albo przytrzymaj palec na widżecie. Na każdym widżecie pojawią się przyciski: przesuń w lewo, przesuń w prawo, **zmień rozmiar** (kolejno 1×1, 2×1, 2×2, 3×1, 3×2 – tylko te, które się mieszczą) i **usuń** (z pytaniem). W trybie edycji widżety nie reagują na dotyk. **Gotowe** kończy edycję. Układ zapisuje się od razu.

Gdy aplikacja widżetu zostanie odinstalowana, na jego miejscu jest karta z komunikatem i przyciskiem **Usuń**.

W **Ustawienia → Wygląd → Samoczynny powrót z sekcji Dom i Pogoda** wybierzesz: wyłączony, po 5, 10 (domyślnie) albo 30 minutach bez dotyku.

### Sekcja Pogoda

Przycisk **Pogoda** w pasku sekcji Panoramy otwiera pełną prognozę (wcześniej otwierał ustawienia pogody). Radio gra dalej, a nocne przyciemnianie, jasność i ochrona przed wypalaniem działają jak w Panoramie.

- **Nagłówek:** miejscowość, mały zegar (dotknięcie wraca do Panoramy), godzina ostatniej **Aktualizacji** (żółta, gdy dane są starsze niż pół godziny) i przycisk **⚙ Ustawienia pogody**.
- **Teraz:** duża ikona, temperatura, najwyższa i najniższa dziś, opis, temperatura odczuwalna, ciśnienie z trendem z ostatnich 3 godzin, wiatr (km/h i kierunek, z którego wieje) oraz wschód i zachód słońca.
- **Najbliższe godziny:** 24 godziny z ikoną (dzień/noc), temperaturą i szansą opadów. Pasek przesuwa się palcem w bok; o północy zamiast godziny jest nazwa nowego dnia.
- **Kolejne dni:** dziś i 4 kolejne dni z ikoną, temperaturą najwyższą i najniższą oraz sumą deszczu (mm) albo śniegu (cm), jeśli ma padać.
- **Ostrzeżenie IMGW:** gdy jest aktywne, nad kartą dni pojawia się wąski pasek z trójkątem. Dotknięcie pokazuje szczegóły, tak jak w stylu Klasycznym.
- Bez danych pogody sekcja pokazuje **Czekam na dane pogody…** i przycisk **Ustawienia pogody**.

Wiatr i sumy opadów pojawią się po pierwszym pobraniu pogody nową wersją (do 15 minut).

### Urodziny z kontaktów

W stylu Panorama zegar może przypominać o urodzinach osób z Kontaktów Google konta zalogowanego na tablecie. Funkcja jest domyślnie wyłączona.

1. Dodaj osobę z datą urodzin na **contacts.google.com** (albo w aplikacji Kontakty na telefonie z tym samym kontem). Rok jest opcjonalny.
2. Na tablecie otwórz **Ustawienia → Urodziny** i włącz **Pokazuj urodziny z kontaktów**.
3. Android zapyta o dostęp do kontaktów – wybierz **Zezwól**. Po wcześniejszej trwałej odmowie przycisk **Zezwól na dostęp do kontaktów** otworzy **Informacje o aplikacji** – tam **Uprawnienia → Kontakty → Zezwól**.
4. **Pokaż podgląd** wyświetla urodziny wykryte w ciągu najbliższego roku. Pusta lista zwykle oznacza, że kontakty jeszcze się nie zsynchronizowały (**Ustawienia tabletu → Konta**).

**Ile dni wcześniej** (0–14, domyślnie 7) określa, od kiedy widać zapowiedź; 0 = tylko w dniu urodzin.

Gdzie widać urodziny:

- **Panorama:** pigułka z tortem pod datą, np. „Michalina · 12. urodziny za 5 dni”, „… jutro”, a w dniu urodzin wyróżniona: „Dziś Michalina kończy 12 lat!”. Bez roku w kontakcie: „Michalina · urodziny za 5 dni” i „Dziś urodziny: Michalina!”. Gdy jest kilka osób, widać najbliższą i „+1”, „+2”; dotknięcie pigułki pokazuje listę wszystkich.
- **Ramka:** dodatkowy wiersz pod datą przy zegarze (w obu układach).
- **Dom i Pogoda:** tort z krótkim tekstem w nagłówku (przy braku miejsca sam tort); dotknięcie pokazuje listę.
- Styl Klasyczny: bez zmian.

Urodziny 29 lutego w roku nieprzestępnym są pokazywane 28 lutego. Imiona są pokazywane bez odmiany. Kafelek odświeża się po starcie, po powrocie z ustawień, o północy i po zmianie kontaktów (najwyżej raz na minutę).

**Prywatność:** zegar czyta tylko imię i datę urodzin, trzyma je wyłącznie w pamięci i nigdzie ich nie wysyła ani nie zapisuje (także w dzienniku diagnostyki – tam trafia tylko liczba wczytanych urodzin). Bez dostępu do kontaktów kafelek się po prostu nie pokazuje.

## Ramka na zdjęcia

Tłem zegara może być pokaz zdjęć z jednego folderu na tablecie. Ustawisz go w **Ustawienia → Tło**.

- **Folder ze zdjęciami…** otwiera systemowe okno wyboru folderu. Aplikacja widzi tylko wskazany folder i nie potrzebuje uprawnienia do zdjęć. Po wyborze rodzaj tła zmienia się na **Ramka na zdjęcia**.
- Android 11 i nowsze nie pozwalają wskazać całej pamięci ani głównego folderu Pobrane. Wybierz konkretny folder, np. `DCIM/Camera`, albo utwórz własny.
- Jeśli na Androidzie 6 nie widać pamięci tabletu, włącz w menu okna wyboru pokazywanie pamięci wewnętrznej.
- **Zmiana zdjęcia co:** 3, 5, 10, 15 albo 30 minut. **Kolejność:** według nazwy, od najstarszych (data pliku) albo losowo.
- Ramka pokazuje do 300 zdjęć leżących bezpośrednio w folderze, bez podfolderów. Dodane i usunięte zdjęcia uwzględniają się same przy następnej zmianie.
- Zdjęcia obracają się zgodnie z zapisanym w nich ustawieniem aparatu. Pliki HEIC działają od Androida 9.
- Dopasowanie, przyciemnienie i rozmycie działają tak samo jak dla pojedynczego obrazu.
- Aplikacja tylko odczytuje zdjęcia: nie zmienia ich i nigdzie nie wysyła. Foldery z dysków w chmurze nie są obsługiwane.

## Teraz gra

Kafelek **Teraz gra** pokazuje muzykę odtwarzaną przez inne aplikacje, np. Spotify, Apple Music czy aplikacje radiowe: okładkę, tytuł, wykonawcę oraz przyciski **poprzedni**, **odtwórz/pauza** i **następny**.

- Kafelek jest domyślnie wyłączony. Włącz go w edytorze układu (pole **Teraz gra** na liście elementów), a następnie ustaw jego położenie i rozmiar.
- Android wymaga zgody na dostęp do powiadomień, aby aplikacja widziała systemowe sesje multimediów. Nadaj ją w **Ustawienia → System → Dostęp do odtwarzanej muzyki** albo dotykając kafelka z komunikatem o braku dostępu. DeskClock nie czyta treści powiadomień i nie łączy się z siecią na potrzeby tej funkcji.
- Gdy żadna aplikacja nie odtwarza muzyki ani nie ma wstrzymanego utworu, kafelek się chowa.
- Okładka pojawia się, jeśli aplikacja ją udostępnia. W przeciwnym razie widać ikonę nuty.
- Przyciski, których aplikacja nie obsługuje, są przygaszone.
- Wbudowane radio internetowe DeskClock nie pojawia się w tym kafelku; ma własną ikonę radia.
- Funkcja wymaga Androida 5.0 lub nowszego.

## Pogoda, efekty i jasność

Pogoda jest pobierana z Open‑Meteo co 15 minut, zgodnie z lokalizacją i modelem wybranym w Ustawieniach. Godzina obok ikony odświeżania na ekranie głównym oznacza czas ostatniego udanego pobrania pogody. Ostrzeżenia IMGW korzystają z ustawionej lokalizacji TERYT i źródła danych IMGW‑PIB.

W **Ustawienia → Efekty** można niezależnie włączyć błyski burzy:

- w dzień,
- w nocy.

Pozostałe elementy burzy i logika rozpoznawania pogody nie zmieniają się.

## Instrukcja i „Co nowego”

- Po pierwszym uruchomieniu świeżej instalacji pojawia się ta instrukcja.
- Instrukcję można ponownie otworzyć w **Ustawienia → Instrukcja obsługi**.
- Po pierwszym uruchomieniu nowej wersji pojawia się okno **Co nowego**, tylko raz dla danego numeru wersji.
- Treść obu okien jest wbudowana w aplikację, więc działa także bez internetu.

## Nowe wersje

Aplikacja sama nie sprawdza ani nie pobiera aktualizacji. Każda nowa wersja jest publikowana jako wydanie z plikiem APK na stronie **https://github.com/misiek781/dom-tablet-zegar/releases**.

- **Android 7.0 i nowszy:** w programie Obtainium dodaj adres `https://github.com/misiek781/dom-tablet-zegar`. Obtainium powiadomi o nowym wydaniu i je zainstaluje.
- **Android 6:** otwórz stronę wydań w przeglądarce, pobierz plik `DeskClock-…-debug.apk` z najnowszego wydania i otwórz go.

Nowa wersja instaluje się na poprzedniej, a ustawienia i układ zostają zachowane.

## Starsze Androidy i certyfikaty

Androidy starsze niż 7.1.1 nie znają części współczesnych certyfikatów głównych (np. Let's Encrypt). DeskClock dołącza brakujące, zaufane certyfikaty i używa ich na takich urządzeniach do połączeń HTTPS: katalogu stacji, strumieni radia, pogody i ostrzeżeń. Weryfikacja certyfikatów i nazw hostów pozostaje włączona.

## Diagnostyka

W **Ustawienia → System → Diagnostyka** znajdują się informacje o wersji, urządzeniu, sieci, pogodzie, kalendarzu, czujnikach i ostatnich błędach. W razie problemów z pogodą lub radiem zacznij od tego ekranu.
