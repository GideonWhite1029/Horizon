<img src="resources/logo.svg" alt="Logo" align="right" width="150">

# Horizon

**Horizon is a Purpur fork with many useful optimizations, configurable vanilla features, and more API supports**

## Features
- **Fully compatible** with Bukkit, Spigot and Paper plugins
- **Mod Protocols** support
- **Linear region file format** support (by [LinearPaper](https://github.com/StupidCraft/LinearPaper))
- **Secure Seed** support
- **Replay API** support (by [Leaves](https://github.com/LeavesMC/Leaves))
- **and more in future**

## API
### [Javadoc](https://repo.timelesswaffle.ru/javadoc/snapshots/dev/gideonwhite1029/horizon/horizon-api/unspecified)
### Dependency Information
Maven
```xml
<repository>
    <id>timelesswaffle-repository</id>
    <url>https://repo.timelesswaffle.ru/snapshots</url>
</repository>
```
```xml
<dependency>
    <groupId>dev.gideonwhite1029.horizon</groupId>
    <artifactId>horizon-api</artifactId>
    <version>unspecified</version>
</dependency>
```

Gradle
```kotlin
repositories {
    maven("https://repo.timelesswaffle.ru/snapshots")
}
```
```kotlin
dependencies {
    compileOnly("dev.gideonwhite1029.horizon:horizon-api:unspecified")
}
```

## Build
Build the Paperclip jar with JDK 25. The jar is written to `horizon-server/build/libs/`.

```shell
./gradlew applyAllPatches && ./gradlew createPaperclipJar
```

## About Issue
When you meet any problems, just ask us, we will do our best to solve it, but remember to state your problem clear and provide enough logs etc.

## Contributing
See [CONTRIBUTING.md](CONTRIBUTING.md) for instructions on working with patches.

## Thank you
Thanks to these projects below. Horizon just mix some of their patches together.

- [Leaves](https://github.com/LeavesMC/Leaves)
- [Leaf](https://github.com/Winds-Studio/Leaf)
- [Gale](https://github.com/GaleMC/Gale)
- [Purpur](https://github.com/PurpurMC/Purpur)
- [Pufferfish](https://github.com/pufferfish-gg/Pufferfish)
- [LinearPaper](https://github.com/StupidCraft/LinearPaper)
- [Canvas](https://github.com/CraftCanvasMC/Canvas)
