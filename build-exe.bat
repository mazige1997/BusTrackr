@echo off
setlocal enabledelayedexpansion
rem BusTrackr Windows EXE build: esbuild bundle + Node SEA + postject

set "ROOT=%~dp0"
set "NODE_EXE=%ROOT%tools\node22\node-v22.11.0-win-x64\node.exe"
set "NPMBIN=%ROOT%tools\npm-tools\node_modules\.bin"
set "WORK=%ROOT%tools\exe-build"

cd /d "%ROOT%"
if exist "%WORK%" rmdir /s /q "%WORK%"
mkdir "%WORK%"
if exist "%ROOT%dist-exe" rmdir /s /q "%ROOT%dist-exe"
mkdir "%ROOT%dist-exe"

echo == 1/5 gen embedded assets ==
"%NODE_EXE%" "%ROOT%tools\gen-embedded.js"
if errorlevel 1 goto :fail

echo == 2/5 esbuild bundle ==
call "%NPMBIN%\esbuild.cmd" "%ROOT%server\exe-entry.js" --bundle --platform=node --target=node18 --outfile="%WORK%\bundle.js" --log-level=warning
if errorlevel 1 goto :fail

echo == 3/5 sea blob ==
> "%WORK%\sea-config.json" echo {"main":"bundle.js","output":"sea-prep.blob","disableExperimentalSEAWarning":true}
pushd "%WORK%"
"%NODE_EXE%" --experimental-sea-config sea-config.json
if errorlevel 1 goto :fail
popd

echo == 4/5 copy node.exe ==
copy /y "%NODE_EXE%" "%ROOT%dist-exe\BusTrackr.exe" >nul

echo == 5/5 postject inject ==
call "%NPMBIN%\postject.cmd" "%ROOT%dist-exe\BusTrackr.exe" NODE_SEA_BLOB "%WORK%\sea-prep.blob" --sentinel-fuse NODE_SEA_FUSE_fce680ab2cc467b6e072b8b5df1996b2 --overwrite
if errorlevel 1 goto :fail

dir "%ROOT%dist-exe\BusTrackr.exe"
echo BUILD OK
exit /b 0

:fail
echo BUILD FAILED
exit /b 1
