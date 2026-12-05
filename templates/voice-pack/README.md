# Шаблон голосового пакета Q05 Cloud

Шаблон **без аудиофайлов**: только список фраз и каталог `tts/` для ваших WAV.

- `phrases.csv` — 401 строка: `file,event,text,required,note` (UTF-8 с BOM, открывается в Excel).
- `phrases.json` — те же данные для скриптов.
- `tts/` — сюда кладите файлы с точными именами из списка.

## Быстрый порядок

1. Выберите нужные группы: базовые `plug/start/end/cut`, число `chg_*`, время `left_*`/`rest_*`, лимит `lim_*`, предупреждения.
2. Сгенерируйте WAV 22050 Гц, 16 бит, моно.
3. Назовите файлы строго как в CSV.
4. Нормализуйте до −16 LUFS / −1.5 dBTP.
5. Скопируйте `tts/*.wav` в `/data/local/tmp/tts/` на ГУ:

```powershell
adb push tts\. /data/local/tmp/tts/
adb shell chmod 644 /data/local/tmp/tts/*.wav
```

6. Проверьте `test.wav` кнопкой проверки, затем реальные события.

## Обязательный минимум

Для событий зарядки: `plug.wav`, `start.wav`, `end.wav`, `cut.wav`. Остальные файлы опциональны; при отсутствии используется Android TTS.

## FFmpeg

```bash
ffmpeg -i input.wav -af "loudnorm=I=-16:TP=-1.5:LRA=11" \
  -ar 22050 -ac 1 -c:a pcm_s16le -sample_fmt s16 output.wav
```

Подробно: [docs/VOICE_PACK.md](../../docs/VOICE_PACK.md).

## Права

Оригинальный голосовой пакет Q05 Cloud не входит и не распространяется. Ваши записи/синтез — ваша ответственность; не используйте чужие голоса и аудио без разрешения.
