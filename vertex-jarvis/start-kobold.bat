@echo off
chcp 65001 >nul
rem ============================================================
rem  VertexJarvis 0.12.3 — запуск KoboldCpp с ВСЕМИ файлами на D:
rem  НИЧЕГО не пишется на C:
rem   - модель и программа лежат на D:\VertexJarvis
rem   - временные файлы (TEMP/TMP) тоже перенаправлены на D:
rem  Честно: KoboldCpp кеш на диск вообще НЕ пишет — модель
rem  живёт в ОЗУ. Единственное место на диске — сам файл модели.
rem ============================================================

set "KOBOLD_DIR=D:\VertexJarvis"

rem --- временные файлы — только на D ---
if not exist "%KOBOLD_DIR%\temp" mkdir "%KOBOLD_DIR%\temp"
set "TEMP=%KOBOLD_DIR%\temp"
set "TMP=%KOBOLD_DIR%\temp"

rem --- проверка файлов ---
if not exist "%KOBOLD_DIR%\koboldcpp.exe" (
    echo [ОШИБКА] Не найден %KOBOLD_DIR%\koboldcpp.exe
    echo Скачай koboldcpp.exe с github.com/LostRuins/koboldcpp
    echo и положи его в папку %KOBOLD_DIR%
    pause
    exit /b 1
)
if not exist "%KOBOLD_DIR%\Qwen3-0.6B-Q4_K_M.gguf" (
    echo [ОШИБКА] Не найдена модель %KOBOLD_DIR%\Qwen3-0.6B-Q4_K_M.gguf
    echo Запусти download-model.bat из vertex-jarvis и перемести
    echo скачанный .gguf в %KOBOLD_DIR%
    pause
    exit /b 1
)

echo Запускаю KoboldCpp: модель Qwen3-0.6B, порт 5001, всё на D: ...
"%KOBOLD_DIR%\koboldcpp.exe" --model "%KOBOLD_DIR%\Qwen3-0.6B-Q4_K_M.gguf" --host 127.0.0.1 --port 5001

rem --- если когда-нибудь поставишь Ollama — держи её модели тоже на D:
rem     в переменных среды Windows добавь OLLAMA_MODELS=D:\VertexJarvis\ollama
rem     (по умолчанию Ollama складывает модели на C: в %USERPROFILE%\.ollama)
