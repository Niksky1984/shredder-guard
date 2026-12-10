@echo off
chcp 65001 >nul
title Shredder Guard - phone control setup
cd /d "%~dp0"
echo.
echo  ===== Shredder Guard: make Guard the Device Owner of his phone =====
echo.
if not exist "platform-tools\adb.exe" (
  echo  Downloading Google's free Android tools ^(platform-tools, about 15 MB^)...
  powershell -NoProfile -Command "Invoke-WebRequest -Uri https://dl.google.com/android/repository/platform-tools-latest-windows.zip -OutFile pt.zip; Expand-Archive pt.zip -DestinationPath . -Force; Remove-Item pt.zip"
)
if not exist "platform-tools\adb.exe" ( echo  Download failed. Check the internet and run this file again. & pause & exit /b )
set ADB=platform-tools\adb.exe
echo  1. Connect his phone with the USB cable and UNLOCK the screen.
echo     If the phone asks "Allow USB debugging?", tick "Always allow" and press Allow.
echo.
pause
%ADB% start-server >nul 2>&1
%ADB% devices
echo.
echo  2. Accounts still on the phone (this list must be EMPTY):
%ADB% shell dumpsys account | findstr /C:"Account {"
echo.
echo  3. Users on the phone (only "User 0" may be here; Second space / Dual apps must be off):
%ADB% shell pm list users
echo.
echo  If you see any account above, remove it on the phone (Settings - Accounts) and run this file again.
echo.
pause
echo  4. Making Shredder Guard the Device Owner...
%ADB% shell dpm set-device-owner com.wordshredder.guard/.GuardAdmin
echo.
echo  "Success: Device owner set" = done. Now add his accounts back on the phone (Google first).
echo  Any error: take a photo of this window and send it to Claude.
echo.
pause
