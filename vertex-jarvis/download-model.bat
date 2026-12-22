@echo off
chcp 65001 >nul
rem ============================================================
rem  VertexJarvis 0.12.2 — скачивание САМОЙ УМНОЙ модели класса
rem  0.5B: Qwen3-0.6B (Q4_K_M, ~474 МБ) для KoboldCpp.
rem  Windows 10 уже умеет curl — ничего ставить не нужно.
rem ============================================================

echo Скачиваю Qwen3-0.6B-Q4_K_M.gguf (~474 МБ)...
echo.

curl -L --progress-bar -o "%~dp0Qwen3-0.6B-Q4_K_M.gguf" "https://huggingface.co/bartowski/Qwen_Qwen3-0.6B-GGUF/resolve/main/Qwen_Qwen3-0.6B-Q4_K_M.gguf"

if errorlevel 1 (
    echo.
    echo [ОШИБКА] Скачивание не удалось. Проверь интернет и запусти ещё раз.
) else (
    echo.
    echo [ГОТОВО] Модель рядом с этим файлом: Qwen3-0.6B-Q4_K_M.gguf
    echo Запусти KoboldCpp:
    echo     koboldcpp.exe --model "%~dp0Qwen3-0.6B-Q4_K_M.gguf"
    echo (порт 5001 — мод подключится сам)
)
echo.
pause
