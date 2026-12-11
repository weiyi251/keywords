// SPDX-FileCopyrightText: 2015 - 2024 Rime community
//
// SPDX-License-Identifier: GPL-3.0-or-later

dependencyResolutionManagement {
    repositories {
        // 本机 dl.google.com DNS 已死：Gradle 9 对 included build 的插件解析在
        // google() 连接失败时熔断整条仓库链（2026-10-26 接入 ML Kit 时实测），
        // init.gradle 注入的镜像排在其后也轮不到。阿里云 google 镜像顶替
        // google() 本体，官方源不再出现在列表里。
        maven("https://maven.aliyun.com/repository/google")
        maven("https://maven.aliyun.com/repository/central")
        maven("https://maven.aliyun.com/repository/gradle-plugin")
        mavenCentral()
        gradlePluginPortal()
    }
    versionCatalogs {
        create("libs") {
            from(files("../gradle/libs.versions.toml"))
        }
    }
}

rootProject.name = "build-logic"
include(":convention")
