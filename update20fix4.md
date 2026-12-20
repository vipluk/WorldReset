# WorldReset v2.0fix4 - Dziennik Aktualizacji (Dla dewelopera / AI)

Wydanie **2.0fix4** dla wtyczki **WorldReset** optymalizuje system wstrzykiwania datapacków (`Datapack Injection`), eliminując zbędne przeładowania (`Bukkit.reloadData()`) oraz dodając czytelną diagnostykę w konsoli (kontynuacja zgłoszenia od **Wind** ze społeczności Discord).

---

## 🛠️ Zmiany Techniczne i Architektoniczne

### 1. Warunkowe przeładowywanie datapacków (`changed` tracking)
* `copyDatapackEntry(File source, File destination)` zwraca teraz `boolean` (`true`, jeśli plik/folder został faktycznie skopiowany lub zaktualizowany; `false`, jeśli identyczny plik `.zip` już istniał).
* Dodano metodę `isDatapackEnabledInEngine(String packFileName)` sprawdzającą przez `DatapackManager` (refleksyjnie), czy paczka `file/<nazwa>` jest już aktywna w silniku.
* `setDatapackEnabledInEngine(...)` zwraca `boolean` wskazujący, czy stan paczki faktycznie uległ zmianie (nie wywołuje `setEnabled`, gdy stan jest już docelowy).
* `injectDatapacksToWorld(...)` wywołuje `refreshPaperDatapacks()` tylko przy nowym pliku lub braku aktywacji oraz `Bukkit.reloadData()` **wyłącznie wtedy, gdy `changed == true`**. Przy braku zmian loguje: `Datapacks in <mainWorld>/datapacks are already up to date and enabled (X pack(s)).`.

### 2. Lepsza diagnostyka błędów (brak cichego `catch (Throwable ignored)`)
* W `refreshPaperDatapacks()`, `isDatapackEnabledInEngine()` i `setDatapackEnabledInEngine()` ignorowane jest wyłącznie `NoSuchMethodException` (starsze silniki bez `DatapackManager`); wszystkie pozostałe błędy są logowane jako `WARNING`.
* Gdy `datapacks.enabled: true`, a folder `WorldReset_Datapacks/` nie zawiera żadnych poprawnych paczek, plugin loguje ostrzeżenie z pełną ścieżką bezwzględną folderu.
* Dodano sprawdzenie wyniku `primaryDatapacks.mkdirs()` oraz logowanie dokładnej ścieżki docelowej przy błędach `IOException`.
* Przy wstrzyknięciu/zmianie paczek dodano notatkę w logu, że datapacki modyfikujące biomy/struktury wymagają pełnego restartu serwera.

---

## 📂 Modyfikowane Pliki w Wersji 2.0fix4

| Ścieżka | Wprowadzone zmiany |
| :--- | :--- |
| [`src/main/java/org/example/worldreset/Main.java`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/src/main/java/org/example/worldreset/Main.java) | Warunkowe `reloadData()`, dodanie `isDatapackEnabledInEngine()`, rozszerzone logowanie diagnostyczne w `injectDatapacksToWorld()` i metodach pomocniczych. |
| [`pom.xml`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/pom.xml) | Podbicie wersji artefaktu Maven z `2.0fix3` na `2.0fix4`. |
| [`src/main/resources/plugin.yml`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/src/main/resources/plugin.yml) | Podbicie wersji pluginu z `2.0fix3` na `2.0fix4`. |
| [`src/main/resources/config.yml`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/src/main/resources/config.yml) | Aktualizacja nagłówka na `# === WorldReset v2.0fix4 Configuration ===`. |
| [`changelog20fix4.md`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/changelog20fix4.md) | Utworzenie changelogu dla społeczności. |
| [`update20fix4.md`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/update20fix4.md) | Utworzenie dziennika technicznego wersji `2.0fix4`. |

---

## 🔍 Weryfikacja Kompilacji i Testy
Projekt został skompilowany za pomocą Mavena:
```powershell
& "C:\Program Files\JetBrains\IntelliJ IDEA 2025.2.4\plugins\maven\lib\maven3\bin\mvn.cmd" clean package "-DskipTests"
```
Wynik: **`BUILD SUCCESS`** (`target/WorldReset-2.0fix4.jar`).

Przeprowadzono testy na żywo na **Paper 26.3** (z **Multiverse-Core 5.8.2**, **VoidGen 2.3.9** i `MasterCutter+v1.8.1-mc26.3.zip`):
- **Czysty start:** paczka skopiowana do `world/datapacks/`, aktywna w `datapack list`, wyświetlona notatka o restarcie dla worldgenu.
- **`/wr reset`:** komunikat `Datapacks in world/datapacks are already up to date and enabled (1 pack(s)).` — **brak zbędnego `reloadData()`**.
- **`/wr datapacks disable`:** czyste usunięcie paczki z `world/datapacks/` i listy `datapack list`.
- **`/wr datapacks enable`:** ponowne wstrzyknięcie i aktywacja w silniku bez błędów.
