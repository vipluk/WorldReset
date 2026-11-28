# Changelog - WorldReset v2.0fix2

### ❤️ Special Thanks
* A huge thank you to **Windriderr** from our [Discord](https://discord.gg/A7WVnYj3BP) for reporting the issue and sharing server logs!

---

### 🐛 Fixed Bugs in v2.0fix2

* 🌍 **Missing or Blocked Nether / The End Fix:**
  * Fixed an issue where servers with the Nether or The End disabled or removed on the main world (for example, by plugins like VoidGen or custom lobby setups) would cause WorldReset to crash and disable itself on startup or during a reset.
  * WorldReset now handles this gracefully, logs a helpful warning in the console, and continues running normally with the available worlds.