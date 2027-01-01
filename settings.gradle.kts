pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "jarvis-agent"

// Модули из spec §5
include(":app")
include(":voice")
include(":nlu")
include(":core")
include(":tools-local")
include(":tools-system")
include(":tools-a11y")
include(":telegram")
include(":llm")
include(":server-api")
include(":tools-server")

// Блок 18, пункт 6: данные здоровья из Health Connect
include(":health")

// Этап 5: умный дом (spec §7) и синхронизация
include(":tools-home")
include(":sync")
