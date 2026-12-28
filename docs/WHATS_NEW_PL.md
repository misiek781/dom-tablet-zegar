# DeskClock — co nowego

## 4.2.x — wersja na tablet domowy

- **Urodziny z kontaktów:** w stylu Panorama pod datą pojawia się pigułka z tortem, np. „Michalina · 12. urodziny za 5 dni”, a w dniu urodzin „Dziś Michalina kończy 12 lat!”. Wiersz z urodzinami jest też w Ramce, a tort w nagłówkach sekcji Dom i Pogoda; dotknięcie pokazuje listę nadchodzących urodzin. Włączysz to w **Ustawienia → Urodziny** (domyślnie wyłączone). Aplikacja prosi wtedy o nowe uprawnienie **Kontakty**; czyta tylko imię i datę urodzin i nigdzie ich nie zapisuje.
- **Sekcja Pogoda w Panoramie:** przycisk **Pogoda** otwiera teraz pełną prognozę zamiast ustawień: warunki teraz (z ciśnieniem, wiatrem, wschodem i zachodem słońca), 24 najbliższe godziny, 5 dni z sumą opadów oraz ostrzeżenie IMGW ze szczegółami po dotknięciu. Ustawienia pogody są pod przyciskiem **⚙** w nagłówku sekcji. Pasek sekcji zostaje widoczny, a Pogoda jest w nim podświetlona.
- **Pasek sekcji:** **Pulpit** jest widoczny zawsze, także przy wyłączonym pasku skrótów. Gdy skróty nigdy nie były ustawiane (np. na nowym profilu użytkownika), a na tablecie są **Hue** i **SmartThings**, trafiają same do skrótów 1 i 2. Przy wielu pozycjach podpisy są mniejsze zamiast uciętych.
- **Sekcja Dom w Panoramie:** nowy przycisk **Dom** otwiera planszę 3×2 z widżetami innych aplikacji, np. SmartThings i Hue. Widżety dodaje się kartą **Dodaj widżet** (Android pyta raz o zgodę), a przyciskiem **Edytuj** lub przytrzymaniem można je przesuwać, zmieniać ich rozmiar i usuwać. Nowa opcja: **Samoczynny powrót z sekcji Dom** (**Ustawienia → Wygląd**, domyślnie po 10 minutach).
- **Stały pasek sekcji:** pasek na dole Panoramy jest teraz widoczny także w Ramce i w Dom, a otwarta sekcja jest podświetlona. Ponowne dotknięcie jej przycisku lub **Wstecz** wraca do Panoramy. Ramka kończy się nad paskiem.
- **Pulpit** ma nową ikonę siatki (także w pasku skrótów stylu Klasycznego), a ikona domku oznacza teraz sekcję **Dom**.
- Ramka: większa ikona pogody przy zegarze.
- **Sekcja Ramka w Panoramie:** przycisk **Ramka** otwiera teraz pełnoekranowy pokaz zdjęć z folderu ramki, z małym zegarem, pogodą i paskiem radia. Dwa zdjęcia pionowe stają obok siebie. Dotknięcie ekranu pokazuje przyciski (powrót, poprzednie, pauza, następne, układ), a przesunięcie palcem zmienia zdjęcie. Radio gra dalej. Nowe opcje: **Układ sekcji Ramka** i **Samoczynny powrót do Panoramy** (**Ustawienia → Tło**).
- **Styl „Panorama”:** nowy wygląd ekranu z dużym zegarem, pogodą na 4 najbliższe godziny, paskiem radia i paskiem sekcji. Włączysz go w **Ustawienia → Wygląd → Styl ekranu**. Domyślny jest nadal **Klasyczny**.
- **Tło „Krajobraz”:** góry, las i jezioro. Słońce, księżyc i kolory zmieniają się według wschodu i zachodu słońca w Twojej miejscowości.
- **Dopasuj z rozmytym tłem:** nowe dopasowanie zdjęcia (**Ustawienia → Tło → Dopasowanie obrazu**). Widać całe zdjęcie, a boki wypełnia jego rozmyta kopia. Działa w obu stylach.
- **Pasek nawigacji:** paski systemowe są teraz domyślnie stale widoczne na zegarze i w edytorze układu. Pełny ekran przywrócisz, wyłączając **Ustawienia → Pasek nawigacji i skróty → Pokazuj pasek nawigacji**.
- **Pasek skrótów:** mały rząd ikon na dole ekranu z przyciskiem **Pulpit** i maksymalnie 4 wybranymi aplikacjami. W nocy przyciemnia się razem z zegarem. Można go wyłączyć.
- **Radio:** nowy katalog z listą polskich stacji filtrowaną podczas pisania i wyszukiwaniem na całym świecie, wyłącznik czasowy (30/60/90 minut) i korektor (**Bas**, **Mowa**) w panelu radia oraz **RDS**, czyli tytuł utworu w polu daty.
- **Ikony pogody Meteocons:** nowy, animowany zestaw dużej ikony pogody z osobnymi ikonami na dzień i noc (**Ustawienia → Wygląd → Zestaw dużej ikony pogody**). Domyślny w nowych instalacjach; w obecnych zostaje wybrany wcześniej zestaw. Animację można wyłączyć. Autor ikon: Bas Milius, licencja MIT.
- Usunięto wbudowane aktualizacje OTA: sekcję **Ustawienia → Aktualizacje**, etykietę **Aktualizacja** na ekranie głównym i sprawdzanie nowych wersji w cyklu odświeżania. Aplikacja nie łączy się już z repozytorium wydań autora.
- **Ramka na zdjęcia:** tłem może być pokaz do 300 zdjęć z folderu wybranego na tablecie, zmieniany co 3–30 minut (**Ustawienia → Tło**). Bez uprawnienia do zdjęć i bez wysyłania ich gdziekolwiek.
- Instrukcja i okno **Co nowego** są wbudowane w aplikację i działają bez internetu.
- Nowe wersje są publikowane jako wydania na stronie **github.com/misiek781/dom-tablet-zegar/releases**. Można je pobrać przeglądarką albo przez Obtainium.
- Nowy kafelek **Teraz gra**: okładka, tytuł i wykonawca muzyki odtwarzanej w innych aplikacjach oraz przyciski poprzedni / odtwórz-pauza / następny. Włącza się go w edytorze układu; wymaga dostępu do powiadomień (**Ustawienia → System → Dostęp do odtwarzanej muzyki**) i Androida 5.0+.
- **Zapasowe połączenie HTTP** (**Ustawienia → Pogoda**) jest domyślnie wyłączone w nowych instalacjach. W obecnych zostaje tak, jak było ustawione. Od poprzedniej wersji HTTPS działa także na Androidzie 6, więc zwykle można tę opcję odznaczyć.
- **Starsze Androidy (przed 7.1.1), w tym Android 6:** katalog stacji i część strumieni HTTPS nie działały z błędem „Trust anchor for certification path not found”. Aplikacja dołącza teraz brakujące, zaufane certyfikaty główne (m.in. Let's Encrypt). Weryfikacja certyfikatów pozostaje włączona.

## 4.1.x — bieżąca paczka

- Panel radia przewija teraz całą zawartość razem z nagłówkiem; przycisk ✕ pozostaje nieruchomy.
- Stacje można układać metodą przeciągnij i upuść w aplikacji oraz przeciąganiem lub przyciskami ↑/↓ w panelu WWW. Oba interfejsy używają jednej kolejności.
- Przy dodawaniu stacji z katalogu można wyświetlić listę dostępnych streamów i wybrać właściwy adres.
- Długie przytrzymanie dowolnego pola poza zegarem otwiera edytor z zaznaczonym tym polem. Zegar nadal otwiera Ustawienia.
- Edytor ma bezpośredni przycisk **⚙ Ustawienia**.
- Każdy zapis layoutu automatycznie zachowuje lokalną kopię poprzedniej wersji; kopię można wczytać z historii.
- Dodano eksport i import layoutu przez systemowe okno plików, z kontrolą kubełków proporcji **4:3 / 20:9 / inne**.
- Wyeksportowany plik może zostać użyty w repo jako nowy domyślny layout świeżych instalacji.
- Dodano wspólny cykl odświeżania liczony od startu aplikacji: co 5 minut zmienia się licznik `n=1,2,3`; pogoda i zaraz po niej ostrzeżenia IMGW są pobierane po 10 sekundach tylko dla `n=1`, kalendarz po 90 sekundach w każdym cyklu, a sprawdzanie OTA po 270 sekundach (**Beta** w każdym cyklu, **Stable** tylko dla `n=3`). Zadania sieciowe działają w tle z niskim priorytetem także podczas odtwarzania radia.
- Dodano instrukcję przy pierwszym uruchomieniu oraz wejście **Instrukcja obsługi** w Ustawieniach. Treść jest pobierana z publicznego repozytorium wydań.
- Po aktualizacji aplikacja pokazuje raz dla danej wersji okno **Co nowego**.
- Błyski burzy mają osobne przełączniki dla dnia i nocy.
- Krótkie dotknięcie zegara zeruje cykl odświeżania do `n=1`; pogoda rusza po 10 sekundach. Długie przytrzymanie nadal otwiera Ustawienia.
- Etykieta **Aktualizacja** na ekranie głównym jest aktywna i otwiera Ustawienia bezpośrednio w sekcji Aktualizacje.
- Automatyczne sprawdzanie OTA pobiera wyłącznie metadane wersji. APK jest pobierane dopiero po potwierdzeniu przez użytkownika.
- Czas ostatniej aktualizacji na ekranie głównym oznacza ostatnie udane pobranie pogody.
- Naprawiono otwieranie katalogu radia na starszych Androidach, wyszukiwanie krótkich nazw (np. „Eska”) oraz zapis stacji wybranej z listy streamów.

## 4.0 — poprzednia wersja

- Elastyczny edytor układu WYSIWYG.
- Radio internetowe i sterowanie radiem z przeglądarki w sieci lokalnej.
- Aktualizacje OTA Stable/Beta z weryfikacją APK.
- Pogoda Open‑Meteo, kalendarz oraz ostrzeżenia IMGW.
