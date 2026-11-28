# WorldReset v2.0fix3 - Dziennik Aktualizacji (Dla dewelopera / AI)

Wydanie **2.0fix3** dla wtyczki **WorldReset** naprawia system wstrzykiwania datapacków (`Datapack Injection`), który nie działał poprawnie na serwerach wieloświatowych oraz na Paper 1.21.x i 26.x (błąd zgłoszony przez użytkownika **Wind** ze społeczności Discord), a także doprecyzowuje komunikat diagnostyczny brakujących wymiarów dla wersji 1.21.x.

---

## 🛠️ Zmiany Techniczne i Architektoniczne

### 1. Naprawa wstrzykiwania datapacków do głównego świata (`injectDatapacksToWorld`)
* **Problem:**
  * Metoda `injectDatapacksToWorld` kopiowała paczki do `new File(Bukkit.getWorldContainer(), targetWorldName + "/datapacks")`, tworząc osierocony, pusty katalog `<gameWorld>/datapacks` w katalogu głównym serwera.
  * Silnik Minecraft/Paper ładuje datapacki wyłącznie z folderu `<mainWorld>/datapacks/` i wymaga odświeżenia oraz włączenia paczek w rejestrze `PackRepository`.
* **Rozwiązanie:**
  * Dodano `getPrimaryWorldDatapacksFolder()`, które wskazuje zawsze `<server_root>/<mainWorld>/datapacks` (zarówno na Paper 1.21.11, jak i Paper 26.3, niezależnie od nazwy głównego świata — np. `world` lub `lobby`).
  * Dodano trwałe śledzenie wstrzykniętych paczek w pliku `.injected_datapacks.txt` (`getInjectedDatapacksHistory()`, `saveInjectedDatapacksHistory()`), dzięki czemu przy wyłączeniu (`/wr datapacks disable`) lub usunięciu paczki z `WorldReset_Datapacks/` usuwane są wyłącznie paczki zarządzane przez WorldReset.
  * Dodano `copyDatapackEntry()` (pomijanie nadpisywania identycznych plików `.zip` po rozmiarze i `lastModified`), `deleteSafely()` (bezpieczne usuwanie z ponowieniem dla blokad plików Windows), `refreshPaperDatapacks()` (refleksyjne `Bukkit.getDatapackManager().refreshPacks()`) oraz `setDatapackEnabledInEngine()` (włączanie/wyłączanie paczek przez `DatapackManager` lub komendę `datapack`).
  * Podpięto synchronizację datapacków w `onEnable()` (tick 1) oraz w komendzie `/wr datapacks` (`enable`, `disable`, toggle).

### 2. Kompatybilność komunikatu `safeCreateDimensionWorld` dla 1.21.x i 26.x
* W `safeCreateDimensionWorld` dodano sprawdzanie obecności pliku `<mainWorld>/dimensions/minecraft/overworld/data/minecraft/world_gen_settings.dat` (Paper 26.x). Na starszych wersjach (1.21.x) komunikat wskazuje `server.properties`, `bukkit.yml` oraz `<mainWorld>/level.dat`.

### 3. Uzupełnienie brakującego klucza językowego `death-invalid-number`
* Dodano brakujący klucz `death-invalid-number` w `messages_en.yml`, `messages_pl.yml` i `messages_de.yml`, eliminując wyświetlanie surowego klucza przy błędnych liczbach w `/wr death <limit>` oraz `/wr damage duration <sekundy>`.

---

## 📂 Modyfikowane Pliki w Wersji 2.0fix3

| Ścieżka | Wprowadzone zmiany |
| :--- | :--- |
| [`src/main/java/org/example/worldreset/Main.java`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/src/main/java/org/example/worldreset/Main.java) | Przebudowa `injectDatapacksToWorld` + metody pomocnicze, podpięcie w `onEnable()` i `/wr datapacks`, doprecyzowanie komunikatu w `safeCreateDimensionWorld`. |
| [`pom.xml`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/pom.xml) | Podbicie wersji artefaktu Maven z `2.0fix2` na `2.0fix3`. |
| [`src/main/resources/plugin.yml`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/src/main/resources/plugin.yml) | Podbicie wersji pluginu z `2.0fix2` na `2.0fix3`. |
| [`src/main/resources/config.yml`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/src/main/resources/config.yml) | Aktualizacja nagłówka na `# === WorldReset v2.0fix3 Configuration ===`. |
| [`changelog20fix3.md`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/changelog20fix3.md) | Utworzenie changelogu dla społeczności z podziękowaniem dla **Wind** (Discord). |
| [`update20fix3.md`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/update20fix3.md) | Utworzenie dziennika technicznego wersji `2.0fix3`. |

---

## 🔍 Weryfikacja Kompilacji i Testy
Projekt został skompilowany za pomocą Mavena:
```powershell
& "C:\Program Files\JetBrains\IntelliJ IDEA 2025.2.4\plugins\maven\lib\maven3\bin\mvn.cmd" clean package "-DskipTests"
```
Wynik: **`BUILD SUCCESS`** (`target/WorldReset-2.0fix3.jar`).

Przeprowadzono testy na żywo na dwóch wersjach silników:
- **Paper 26.3 (`MasterCutter+v1.8.1-mc26.3.zip`):** datapack wstrzyknięty do `world/datapacks/`, widoczny i aktywny w `datapack list`, brak osieroconego katalogu `game_world/` w root serwera, poprawne czyszczenie po `/wr datapacks disable` oraz ponowna aktywacja po `/wr datapacks enable` i `/wr reset`.
- **Purpur 1.21.11 (`test_wr_dp`):** `WorldReset v2.0fix3 enabled.` bez błędów, datapack wstrzyknięty do `world/datapacks/` i aktywny w `datapack list` (również po `/wr reset`), brak wstrzykiwania do `game_world/datapacks/`, poprawne usunięcie po `/wr datapacks disable`.
