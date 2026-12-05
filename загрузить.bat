@echo off
title AI Pin - backup to GitHub
cd /d "%~dp0"

echo ========================================
echo   AI Pin: uploading to GitHub
echo ========================================
echo.

git add -A

git commit -m "Update %date% %time%" >nul 2>&1
if errorlevel 1 (
    echo No changes to save.
) else (
    echo Changes committed.
)

echo.
echo Pushing to GitHub...
git push
if errorlevel 1 (
    echo.
    echo ERROR: push failed. Check internet connection.
) else (
    echo.
    echo DONE. Code: https://github.com/adidasd40-maker/AI-Pin
)

echo.
pause