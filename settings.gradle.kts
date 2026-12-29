// 依赖源顺序：官方源优先，阿里云镜像兜底。
// Gradle 遇到镜像 5xx 会直接失败、不会继续尝试后续仓库，
// 因此不能把镜像排在官方源前面，否则 GitHub Actions CI 会被偶发 502 打断。
pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
        // 阿里云镜像（官方源不可用时兜底）
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
        maven("https://maven.aliyun.com/repository/gradle-plugin")
    }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // 阿里云镜像（官方源不可用时兜底）
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/public")
    }
}

rootProject.name = "SubwayRoad"
include(":app")
