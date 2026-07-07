[![Maven Central](https://img.shields.io/maven-central/v/dev.eastar/eastar-pref-runtime.svg)](https://central.sonatype.com/artifact/dev.eastar/eastar-pref-runtime)

# EastarPreferences

Generate type-safe SharedPreferences/DataStore accessors from a Kotlin interface with KSP.

Annotate an interface with `@Preferences` or `@DataStore`, and the KSP processor generates a singleton `object` that implements it — no boilerplate, no magic strings, full IDE completion.

---

## Installation

```kotlin
// build.gradle.kts
plugins {
    id("com.google.devtools.ksp") version "2.2.20-2.0.3"
}

dependencies {
    implementation("dev.eastar:eastar-pref-annotation:2.0.0")
    implementation("dev.eastar:eastar-pref-runtime:2.0.0")
    ksp("dev.eastar:eastar-pref-processor:2.0.0")
}
```

> **Minimum SDK**: Android API 21. Kotlin 2.0+ required for the KSP plugin version above.

---

## Module Structure

| Module | Role |
|---|---|
| `eastar-pref-annotation` | `@Preferences`, `@DataStore`, `@Key`, `@Flow`, `@Contains`, `@Remove`, and default-value annotations |
| `eastar-pref-processor` | KSP processor — reads the annotated interfaces and writes the generated objects into `build/generated/ksp/` |
| `eastar-pref-runtime` | `PrefsRuntime` / `DataStoreRuntime` — the thin runtime that generated objects call to obtain the underlying `SharedPreferences` / `DataStore` instance; also provides `overrideForTest` for unit tests |

---

## Annotation API

### Class-level annotations

| Annotation | Target | Parameters | Description |
|---|---|---|---|
| `@Preferences` | `interface` | `name`, `export`, `clear`, `change` | Generates `object <Name>Preferences : <Name>` backed by SharedPreferences |
| `@DataStore` | `interface` | `name`, `export`, `clear` | Generates `object <Name>DataStore : <Name>` backed by DataStore\<Preferences\> |

**`@Preferences` parameters**

| Parameter | Type | Default | Description |
|---|---|---|---|
| `name` | `String` | `""` | SharedPreferences file name. Empty = interface simple name. Must match existing file name to keep stored data. |
| `export` | `Boolean` | `false` | Exposes `prefs: SharedPreferences` as `public` (for direct listener registration). |
| `clear` | `Boolean` | `false` | Generates `fun clear()` that removes all keys. |
| `change` | `Boolean` | `false` | Generates `onChange(listener)` / `onChange(null)` for change callbacks. |

**`@DataStore` parameters**

| Parameter | Type | Default | Description |
|---|---|---|---|
| `name` | `String` | `""` | DataStore file name (stored as `files/datastore/<name>.preferences_pb`). Empty = interface simple name. |
| `export` | `Boolean` | `false` | Exposes `dataStore: DataStore<Preferences>` as `public`. |
| `clear` | `Boolean` | `false` | Generates `suspend fun clear()` that removes all keys. |

### Property/function annotations

| Annotation | Target | Description |
|---|---|---|
| `@Key(key, prefix, postfix)` | property, function | Override the storage key. `key` empty = property name. Final key = `prefix + key + postfix`. |
| `@Flow` | property (SharedPreferences only) | Generates `<name>Flow: Flow<T>` — emits current value on collect, then on each change. |
| `@Contains` | property, function | Generates `contains<Name>(): Boolean`. |
| `@Remove` | property, function | Generates `remove<Name>()`. |
| `@IntDefault(value)` | property, function | Default value for `Int`. Missing = 0. |
| `@StringDefault(value)` | property, function | Default value for non-null `String`. Missing = `""`. `String?` always defaults to null. |
| `@LongDefault(value)` | property, function | Default value for `Long`. Missing = 0L. |
| `@BooleanDefault(value)` | property, function | Default value for `Boolean`. Missing = false. |
| `@FloatDefault(value)` | property, function | Default value for `Float`. Missing = 0f. |
| `@EnumDefault(value)` | property | Default enum constant name for non-null enum. `enum?` always defaults to null. Missing = first declared constant. |

### Supported property types

`Boolean`, `Int`, `Long`, `Float`, `String`, `String?`, `Set<String>`, `Set<String>?`, enum class, nullable enum class.

Enum values are stored as their `.name` string. An unknown stored string falls back to the default.

---

## SharedPreferences — Quick Start

### Naming rule

The interface name **must not** end with `"Preferences"`. The processor appends `"Preferences"` automatically:

| Interface | Generated object |
|---|---|
| `interface App` | `object AppPreferences` |
| `interface UserSession` | `object UserSessionPreferences` |
| `interface FooPreferences` | compile error |

### Example spec (`App.kt`)

```kotlin
@Preferences(name = "app", clear = true)
interface App {
    var nickname: String?

    @Key("slideshow_interval")
    @IntDefault(2000)
    var slideInterval: Int

    @StringDefault("F")
    var payment: String

    @LongDefault(0)
    var lastSync: Long

    @FloatDefault(1.0f)
    var volume: Float

    @Flow
    @BooleanDefault(true)
    var pushEnabled: Boolean

    @Contains
    @Remove
    @Key("invite_noti")
    var sharePush: Boolean

    @Key("recent_tags")
    var recentTags: Set<String>
    var favoriteIds: Set<String>?

    @EnumDefault("SYSTEM")
    var theme: Theme
    var fallbackTheme: Theme?
}
```

### Generated usage

```kotlin
// Read
val interval: Int = AppPreferences.slideInterval   // 2000 if not set
val nick: String? = AppPreferences.nickname        // null if not set
val t: Theme = AppPreferences.theme                // Theme.SYSTEM if not set
val ft: Theme? = AppPreferences.fallbackTheme      // null if not set

// Write
AppPreferences.slideInterval = 5000
AppPreferences.theme = Theme.DARK
AppPreferences.nickname = null

// Set<String>
AppPreferences.recentTags = setOf("kotlin", "android")
AppPreferences.favoriteIds = null

// @Flow — observe pushEnabled
AppPreferences.pushEnabledFlow
    .onEach { enabled -> updateUI(enabled) }
    .launchIn(lifecycleScope)

// @Contains / @Remove (generated because @Contains and @Remove are on sharePush)
val exists: Boolean = AppPreferences.containsSharePush()
AppPreferences.removeSharePush()

// clear() (generated because clear = true)
AppPreferences.clear()
```

### Dynamic-key functions

When the same key prefix is reused for multiple user-scoped entries, declare a function in the interface instead of a property. The first parameter is the runtime key; the processor generates a getter, setter, or remove function accordingly.

```kotlin
@Preferences(name = "user_cache")
interface UserCache {
    // getter: fun getScore(userId: String): Int
    @IntDefault(0)
    fun getScore(userId: String): Int

    // setter: fun setScore(userId: String, value: Int)
    fun setScore(userId: String, value: Int)

    // remove: fun removeScore(userId: String)  — must start with "remove"
    fun removeScore(userId: String)

    // contains: fun containsScore(userId: String): Boolean  — must start with "contains"
    fun containsScore(userId: String): Boolean

    // prefix/postfix applied at runtime
    @Key(prefix = "badge_")
    @IntDefault(0)
    fun getBadge(userId: String): Int
}
```

Generated usage:

```kotlin
UserCachePreferences.setScore("u123", 42)
val score = UserCachePreferences.getScore("u123")   // 42
UserCachePreferences.removeScore("u123")
val badge = UserCachePreferences.getBadge("u123")   // key = "badge_u123"
```

> **Limitation**: dynamic-key functions support `Boolean`, `Int`, `Long`, `Float`, `String`, and `String?` only. `Set<String>` and enum are **not** supported as dynamic-key types.

---

## DataStore — Quick Start

### Naming rule

The interface name + `"DataStore"` forms the generated object name:

| Interface | Generated object |
|---|---|
| `interface AppSettings` | `object AppSettingsDataStore` |

### Example spec (`AppSettings.kt`)

```kotlin
@DataStore(name = "settings", clear = true)
interface AppSettings {
    @BooleanDefault(true)
    val darkMode: Flow<Boolean>

    @Key("theme")
    @EnumDefault("SYSTEM")
    val theme: Flow<Theme>
}
```

### Generated usage

```kotlin
// Observe (collect in coroutine scope)
AppSettingsDataStore.darkMode
    .onEach { dark -> applyTheme(dark) }
    .launchIn(lifecycleScope)

// One-shot read (suspend)
val isDark: Boolean = AppSettingsDataStore.isDarkMode()
val t: Theme = AppSettingsDataStore.getTheme()

// Write (suspend)
AppSettingsDataStore.setDarkMode(false)
AppSettingsDataStore.setTheme(Theme.DARK)

// clear() (generated because clear = true)
AppSettingsDataStore.clear()
```

> For a `val darkMode: Flow<Boolean>` property, the processor auto-derives:
> `isDarkMode()` (Boolean getter uses `is` prefix), `setDarkMode(value)`, and the `darkMode` flow itself.
> For non-Boolean flows the getter prefix is `get`.

---

## Testing

Generated objects delegate to `PrefsRuntime` / `DataStoreRuntime`, so you can inject in-memory implementations in unit tests — no Android framework needed.

### SharedPreferences test

```kotlin
class AppPreferencesTest {
    @BeforeEach fun setUp() {
        val stores = HashMap<String, SharedPreferences>()
        PrefsRuntime.overrideForTest { name ->
            stores.getOrPut(name) { InMemorySharedPreferences() }
        }
    }
    @AfterEach fun tearDown() { PrefsRuntime.reset() }

    @Test fun `default values`() {
        assertThat(AppPreferences.slideInterval).isEqualTo(2000)
        assertThat(AppPreferences.theme).isEqualTo(Theme.SYSTEM)
        assertThat(AppPreferences.nickname).isNull()
    }
}
```

### DataStore test

```kotlin
class AppSettingsTest {
    @TempDir lateinit var tmp: File

    @BeforeEach fun setUp() {
        val stores = HashMap<String, DataStore<Preferences>>()
        DataStoreRuntime.overrideForTest { name ->
            stores.getOrPut(name) {
                PreferenceDataStoreFactory.create { File(tmp, "$name.preferences_pb") }
            }
        }
    }
    @AfterEach fun tearDown() { DataStoreRuntime.reset() }

    @Test fun `theme flow`() = runTest {
        assertThat(AppSettingsDataStore.theme.first()).isEqualTo(Theme.SYSTEM)
        AppSettingsDataStore.setTheme(Theme.DARK)
        assertThat(AppSettingsDataStore.getTheme()).isEqualTo(Theme.DARK)
    }
}
```

---

## Migration: v1 (`@Pref`) → v2 (`@Preferences` / `@DataStore`)

v2.0.0 is a **breaking change**. The kapt-based `@Pref data class` API is removed entirely.

| | v1 (kapt) | v2 (KSP) |
|---|---|---|
| Processor | `kapt` | `ksp` |
| Spec type | `@Pref data class` | `@Preferences interface` / `@DataStore interface` |
| DataStore support | No | Yes |
| Artifact group | `com.github.eastar-dev.EastarPreferences` (JitPack) | `dev.eastar` (Maven Central) |

### Steps

1. Replace `kapt("…pref_annotation_generator…")` with `ksp("dev.eastar:eastar-pref-processor:2.0.0")`.
2. Replace `implementation("…pref_annotation…")` with `implementation("dev.eastar:eastar-pref-annotation:2.0.0")` and add `implementation("dev.eastar:eastar-pref-runtime:2.0.0")`.
3. Convert each `@Pref data class Foo(val bar: Type)` to `@Preferences interface Foo { var bar: Type }`.
   - Interface name must **not** end with `"Preferences"`.
   - Add `@Key`, `@IntDefault`, etc. where the old data class provided defaults.
4. Remove any `jitpack` repository entry — EastarPreferences is now on Maven Central.

### What is not supported in v2

- Dynamic-key functions do **not** support `Set<String>` or enum types. Use property declarations for those.

---

## Publishing (maintainers only)

EastarPreferences is published to Maven Central via the [vanniktech Maven Publish plugin](https://github.com/vanniktech/gradle-maven-publish-plugin). Publishing requires Sonatype Central Portal credentials and a GPG signing key configured in `~/.gradle/gradle.properties` (never committed to the repository).

```bash
./gradlew publishAndReleaseToMavenCentral --no-configuration-cache
```

---

## License

```
Copyright 2019 eastar Jeong

Licensed under the Apache License, Version 2.0 (the "License");
you may not use this file except in compliance with the License.
You may obtain a copy of the License at

    http://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software
distributed under the License is distributed on an "AS IS" BASIS,
WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
See the License for the specific language governing permissions and
limitations under the License.
```
