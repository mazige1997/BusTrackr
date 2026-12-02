@echo off
setlocal
rem 本地构建 JNI 库：需要 Android NDK 27 + cargo-ndk
set HERE=%~dp0
if "%ANDROID_NDK_HOME%"=="" set ANDROID_NDK_HOME=%ANDROID_HOME%\ndk\27.2.12479018
cd /d "%HERE%rust"
rem cargo-ndk >= 4 通过 ANDROID_NDK_HOME 定位 NDK
cargo ndk -t arm64-v8a -t armeabi-v7a -t x86_64 -o ..\app\src\main\jniLibs build --release
if errorlevel 1 exit /b 1
echo RUST BUILD OK -^> %HERE%app\src\main\jniLibs
