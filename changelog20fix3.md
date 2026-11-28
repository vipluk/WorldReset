# Changelog - WorldReset v2.0fix3

### ❤️ Special Thanks
* A huge thank you to **Windriderr** from our [Discord](https://discord.gg/A7WVnYj3BP) for reporting the datapack injection issue!

---

### 🐛 Fixed Bugs in v2.0fix3

* 📦 **Datapack Injection Fix:**
  * Fixed an issue where WorldReset placed datapacks into an unused folder in the server root instead of the server's main world `datapacks` folder, causing datapacks not to load.
* 💬 **Missing Language Key Fix:**
  * Added the missing `death-invalid-number` message across English, Polish, and German language files so invalid number inputs in `/wr death` and `/wr damage duration` display a proper message instead of a raw key.