@echo off
setlocal enabledelayedexpansion
cd /d "%~dp0"

echo ============================================================
echo  DinoPath Merge — Launch Test Bot
echo ============================================================
echo.

REM ── Config ──────────────────────────────────────────────────
set "BRAIN_PORT=25570"

REM ── Step 0: Kill stale Node processes ───────────────────────
echo [0/3] Stopping stale Node.js processes...
taskkill /F /IM node.exe 2>nul
echo.

REM ── Step 1: Start planner ───────────────────────────────────
echo [1/3] Starting planner on port %BRAIN_PORT%...
start "DinoPath Planner" cmd /c "node planner\planner.js %BRAIN_PORT%"
echo [1/3] Planner starting...
timeout /t 2 /nobreak >nul
echo.

REM ── Step 2: Build mod ───────────────────────────────────────
echo [2/3] Building Java mod...
call gradlew.bat build
if %errorlevel% neq 0 (
    echo [ERROR] Build failed!
    pause
    exit /b 1
)
echo [2/3] Build successful.
echo.

REM ── Step 3: Launch Minecraft client ─────────────────────────
echo [3/3] Launching Minecraft + DinoPath mod...
echo       Connect to a 1.8.9 server when the client opens.
echo       Use /goto ~5 ~ ~ for a 5-block forward test.
echo       Use /pathmode basic ^| traverse ^| build to change profile.
echo.
call gradlew.bat runClient

echo.
echo ============================================================
echo  DinoPath session ended.
echo ============================================================
pause
