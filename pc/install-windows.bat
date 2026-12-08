@echo off
rem Двойной щелчок: установка/обновление программ на очках XREAL One Pro.
chcp 65001 >nul
powershell -NoProfile -ExecutionPolicy Bypass -File "%~dp0xreal-install.ps1" %*
