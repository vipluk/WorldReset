# WorldReset v2.0fix2 - Dziennik Aktualizacji (Dla dewelopera / AI)

Wydanie **2.0fix2** dla wtyczki **WorldReset** rozwiązuje problem wyłączania się pluginu przy starcie lub resecie świata na serwerach Paper 26.x, których główny świat nie posiada definicji wymiarów Netheru lub Endu (błąd zgłoszony przez użytkownika **Wind** ze społeczności Discord).

---

## 🛠️ Zmiany Techniczne i Architektoniczne

### 1. Odporne ładowanie wymiarów Nether i End (`safeCreateDimensionWorld`)
* **Problem:**
  * Na silnikach Paper 26.x, jeśli główny świat serwera (np. `lobby` wygenerowane przez `VoidGen`) nie posiada wpisów `minecraft:the_nether` lub `minecraft:the_end` w pliku `<mainWorld>/dimensions/minecraft/overworld/data/minecraft/world_gen_settings.dat`, wywołanie `Bukkit.createWorld(...)` dla `<gameWorld>_nether` lub `<gameWorld>_the_end` rzuca wyjątek `java.lang.IllegalStateException: Missing configured level stem`.
  * Ponieważ wyjątek nie był przechwytywany w `loadGameWorlds()` ani podczas generowania nowego świata w trakcie resetu, cały plugin ulegał awaryjnemu wyłączeniu (`Disabling WorldReset`).
* **Rozwiązanie:**
  * Wprowadzono wspólną metodę pomocniczą `safeCreateDimensionWorld(WorldCreator creator, String dimensionLabel)` w [`Main.java`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/src/main/java/org/example/worldreset/Main.java).
  * Metoda przechwytuje `IllegalStateException` (w szczególności `Missing configured level stem`) oraz ogólne wyjątki `Exception`, wypisuje w konsoli czytelne ostrzeżenie wraz z instrukcją naprawy (`world_gen_settings.dat`) i zwraca `null`.
  * Zaktualizowano oba miejsca tworzenia wymiarów Nether i The End: `loadGameWorlds()` oraz procedurę resetu świata.
  * Wszystkie dalsze operacje wtyczki (`applySavedGameRules`, `setDifficulty`, `saveGameWorlds`, `unloadWorld`, `onPortal`, `onEntityPortal`) były już wcześniej zabezpieczone przed wartością `null`, dzięki czemu plugin działa stabilnie na samym Overworldzie.

---

## 📂 Modyfikowane Pliki w Wersji 2.0fix2

| Ścieżka | Wprowadzone zmiany |
| :--- | :--- |
| [`src/main/java/org/example/worldreset/Main.java`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/src/main/java/org/example/worldreset/Main.java) | Dodanie metody `safeCreateDimensionWorld(WorldCreator, String)` oraz użycie jej przy ładowaniu/tworzeniu `_nether` i `_the_end` w `loadGameWorlds()` oraz podczas resetu świata. |
| [`pom.xml`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/pom.xml) | Podbicie wersji artefaktu Maven z `2.0fix` na `2.0fix2`. |
| [`src/main/resources/plugin.yml`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/src/main/resources/plugin.yml) | Podbicie wersji pluginu z `2.0fix` na `2.0fix2`. |
| [`src/main/resources/config.yml`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/src/main/resources/config.yml) | Aktualizacja nagłówka na `# === WorldReset v2.0fix2 Configuration ===`. |
| [`changelog20fix2.md`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/changelog20fix2.md) | Utworzenie changelogu dla graczy i społeczności z podziękowaniem dla **Wind** (Discord). |
| [`update20fix2.md`](file:///c:/Users/vipluk/.gemini/antigravity-ide/scratch/WorldRest/update20fix2.md) | Utworzenie dziennika technicznego wersji `2.0fix2`. |

---

## 🔍 Weryfikacja Kompilacji i Testy
Projekt został skompilowany za pomocą Mavena:
```powershell
& "C:\Program Files\JetBrains\IntelliJ IDEA 2025.2.4\plugins\maven\lib\maven3\bin\mvn.cmd" clean package "-DskipTests"
```
Wynik: **`BUILD SUCCESS`** (`target/WorldReset-2.0fix2.jar`).

Dodatkowo przeprowadzono test na żywo na serwerze **Paper 26.3** ze światem `world_repro_no_nether` (pozbawionym definicji `minecraft:the_nether` oraz `minecraft:the_end` w `world_gen_settings.dat`): plugin wypisał czytelne ostrzeżenia dla obu wymiarów, nie rzucił wyjątku i uruchomił się poprawnie (`WorldReset v2.0fix2 enabled.`).
