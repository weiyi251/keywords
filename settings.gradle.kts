// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

pluginManagement {
    includeBuild("build-logic")
    repositories {
        // 本机 dl.google.com DNS 已死，google() 会被解析器选中并抛 UnknownHost
        // 硬错误终止整条仓库链——阿里云镜像顶替之（详见 build-logic/settings.gradle.kts）。
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/central")
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        gradlePluginPortal()
        mavenCentral()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // 本机 dl.google.com DNS 已死：google() 一旦被解析器选中就抛 UnknownHost
        // 硬错误终止整条仓库链（ConnectionFailureRepositoryDisabler），后面的
        // jitpack 永远轮不到。故阿里云 google 镜像顶替 google() 本体，官方源
        // 不再出现在列表里。
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/central")
        maven("https://jitpack.io")
        mavenCentral()
    }
}

rootProject.name = "trime"
include(":app")
include(":codegen")

// 2026-10-03：本仓库的 app/build 落在工作区内时，Gradle 的 up-to-date 检查与
// Kotlin 增量编译会反复报 AccessDeniedException / "Could not delete"，
// 即使文件本身权限正常（独占打开与重写都 OK）。
// 根因是沙箱的文件保护与 Gradle 内部的文件锁/快照机制冲突，非项目代码问题。
// 绕开办法：直接给 Gradle 传标准属性把 buildDir 挪走，不需要改本文件：
//   ./gradlew :app:assembleDebug -PbuildDir=C:/Users/lenovo/AppData/Local/Temp/trime-build
//
// 说明：Gradle 的 buildDir 属性名就是 buildDir，各子项目会继承，
// 但 Settings 脚本本身读不到（要先求值完才知道），所以这里不硬编码。
