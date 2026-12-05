package ru.q05cloud.app;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Переводит технические строки book.log в человеческий вид.
 * Сам файл не меняется — там остаются коды и адреса свойств для отладки,
 * а на экране «Журнал» показывается понятный текст.
 */
public final class Journal {
    private static final Pattern LINE =
            Pattern.compile("^(\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}) (.*)$");
    private static final Pattern CLIMATE =
            Pattern.compile("климат: было (\\S+); setf 0x[0-9a-fA-F]+ area=\\d+ = ([\\d,.]+) OK; стало (\\S+)");
    private static final Pattern MODE_SET =
            Pattern.compile("режим: .*=\\s*(\\d+)\\s*OK");
    private static final Pattern TIME_HHMM =
            Pattern.compile("(\\d{2}\\.\\d{2} в \\d{2}:\\d{2})");
    private static final Pattern RESERVE_CODE =
            Pattern.compile("code=(\\S+)");
    private static final Pattern RETRY_AT =
            Pattern.compile("(?:повтор )?бронь через (\\d+) мин \\((\\S+)\\)");
    private static final Pattern RETRY_FAIL =
            Pattern.compile("бронь не встала — повтор через (\\d+) мин");

    private Journal() { }

    /** Служебные строки, которые в человеческом журнале не показываем. */
    private static final String HIDE = "\u0000";

    /** Многострочный журнал: каждая строка переводится отдельно. */
    private static String seatText(String s) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(
                "водитель: подогрев=(\\d+) вентиляция=(\\d+)(?: таймер=(\\d+)м| без таймера); пассажир: подогрев=(\\d+) вентиляция=(\\d+)(?: таймер=(\\d+)м| без таймера)")
                .matcher(s);
        if (!m.find()) return "Сиденья: " + s;
        String drv = seatSide(m.group(1), m.group(2), m.group(3));
        String pas = seatSide(m.group(4), m.group(5), m.group(6));
        return "Сиденья: водитель — " + drv + "; пассажир — " + pas + ".";
    }

    private static String seatSide(String heatS, String ventS, String minS) {
        int heat = Integer.parseInt(heatS);
        int vent = Integer.parseInt(ventS);
        int min = minS == null ? 0 : Integer.parseInt(minS);
        if (heat <= 0 && vent <= 0) return "выкл";
        StringBuilder b = new StringBuilder();
        if (heat > 0) b.append("подогрев ").append(heat);
        if (vent > 0) {
            if (b.length() > 0) b.append(", ");
            b.append("вентиляция ").append(vent);
        }
        if (min > 0) {
            if (b.length() > 0) b.append(", ");
            b.append("таймер ").append(min).append(" мин");
        }
        return b.toString();
    }

    public static String humanLog(String raw) {
        if (raw == null || raw.isEmpty()) return raw;
        StringBuilder sb = new StringBuilder();
        for (String line : raw.split("\n")) {
            if (line.trim().isEmpty()) continue;
            String h = human(line);
            if (HIDE.equals(h)) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(h);
        }
        return sb.toString();
    }

    public static String human(String line) {
        String time = "";
        String msg = line;
        Matcher lm = LINE.matcher(line);
        if (lm.matches()) {
            time = lm.group(1);
            msg = lm.group(2);
        }
        String out = translate(msg);
        if (HIDE.equals(out)) return HIDE;
        if (out == null) out = msg;
        out = softLower(out);
        return time.isEmpty() ? out : time + "  " + out;
    }

    /** «Автоматически: Бронь …» → «Автоматически: бронь …» (кроме аббревиатур). */
    private static String softLower(String s) {
        int i = s.indexOf(": ");
        if (i < 0 || i + 2 >= s.length()) return s;
        char c = s.charAt(i + 2);
        if (!Character.isUpperCase(c)) return s;
        if (i + 3 < s.length()) {
            char next = s.charAt(i + 3);
            // «AUTO», «A/C», «T-Box», одиночное «Я» — аббревиатуры, не трогаем.
            if (Character.isUpperCase(next) || !Character.isLetter(next)) return s;
        }
        return s.substring(0, i + 2) + Character.toLowerCase(c) + s.substring(i + 3);
    }

    private static String translate(String m) {
        String prefix = "";

        // Диагностика шины и служебные дампы — не для экрана «Журнал».
        if (m.startsWith("[шина] ")) {
            return m.startsWith("[шина] ошибка")
                    ? "Связь с машиной: не удалось прочитать параметр."
                    : HIDE;
        }
        if (m.startsWith("[reserve] say")) return HIDE;
        if (m.startsWith("battery:") || m.startsWith("read:")
                || m.startsWith("readf:") || m.startsWith("rf ")
                || m.startsWith("poly ") || m.startsWith("carprops:")) return HIDE;

        // Озвучка событий
        if (m.startsWith("[озвучка] ")) {
            String r = m.substring(10);
            if (r.startsWith("проверка:")) {
                return r.contains("dev=") ? "Проверил голос: сказал фразу."
                        : "Проверка голоса не удалась: " + cut(r, 70);
            }
            // Предупреждения (двери, багажник, шины): сама причина уже записана
            // отдельной строкой, здесь показываем только сбой.
            if (r.startsWith("предупреждение:") || r.startsWith("двери:")) {
                return r.contains("dev=") ? HIDE
                        : "Не смог озвучить предупреждение: " + cut(r, 70);
            }
            return r.contains("dev=") ? "Озвучил событие зарядки."
                    : "Озвучка сорвалась: " + cut(r, 70);
        }
        if (m.startsWith("озвучка: ")) {
            return "Озвучка: не удалось запустить сервис.";
        }
        if (m.startsWith("[зарядка] ")) {
            String r = m.substring(10);
            if (r.startsWith("plug")) return "Зарядка: пистолет вставлен.";
            if (r.startsWith("start")) return "Зарядка: началась.";
            if (r.startsWith("end")) return "Зарядка: завершена.";
            if (r.startsWith("cut")) return "Зарядка: прервана.";
            if (r.startsWith("старт:")) return HIDE;   // стартовое состояние, не событие
            if (r.startsWith("остановилась")) return HIDE;   // техническая деталь для отладки
            return "Зарядка: " + cut(r, 80);
        }

        if (m.startsWith("[двери-диаг] ")) return HIDE;
        if (m.startsWith("[двери] ")) {
            return "Дверь открыта на ходу — предупредил.";
        }
        if (m.startsWith("[багажник] ")) {
            return "Багажник открыт на ходу — предупредил.";
        }
        if (m.startsWith("[шины] ")) {
            String s = m.substring(7).trim();
            int p = s.indexOf('(');
            if (p > 0) s = s.substring(0, p).trim();
            if (s.startsWith("низкое давление:")) s = s.substring(16).trim();
            return s.isEmpty() ? "Низкое давление в шинах — предупредил."
                    : "Низкое давление: " + s + " — предупредил.";
        }

        if (m.startsWith("[старт] ")) {
            m = m.substring(8);
        } else if (m.startsWith("[авто] ")) {
            prefix = "Автоматически: ";
            m = m.substring(7);
        } else if (m.startsWith("[кнопка] ") || m.startsWith("[вручную] ")) {
            prefix = "По кнопке: ";
            m = m.substring(m.indexOf(']') + 2);
        } else if (m.startsWith("[reserve] ")) {
            m = m.substring(10);
        } else if (m.startsWith("[тумблер] ")) {
            m = m.substring(10);
        } else if (m.startsWith("[cmd] ")) {
            prefix = "Команда: ";
            m = m.substring(6);
        }

        // Отладочное проигрывание клипа
        if (m.startsWith("клип ")) {
            String name = m.substring(5);
            int sp = name.indexOf(' ');
            return "Проверил звук: " + (sp > 0 ? name.substring(0, sp) : name);
        }

        // Диагностика T-Box — в человеческом журнале не нужна
        if (m.startsWith("[tbox] ")) return HIDE;
        // Техническая диагностика предупреждений
        if (m.startsWith("[диаг] ")) return HIDE;

        // Караул
        if (m.startsWith("караул:")) {
            String r = m.substring(7).trim();
            boolean ok = r.contains("code=000000") || r.contains("ok=true");
            return prefix + (ok ? "Караул включён — машина под охраной."
                    : "Не смог включить караул — сервис не ответил.");
        }

        // Сиденья: техническую строку превращаем в человеческую.
        if (m.startsWith("сиденья:")) {
            return prefix + seatText(m.substring("сиденья:".length()).trim());
        }

        // Звук на малой скорости (AVAS)
        if (m.startsWith("AVAS авто-off")) {
            return "AVAS включён — звук на малой скорости отключён.";
        }
        if (m.startsWith("AVAS не трогать")) {
            return "AVAS выключен — звук на малой скорости вернулся.";
        }
        if (m.startsWith("AVAS:")) {
            return m.contains("code=000000")
                    ? prefix + "AVAS выключен — звук на малой скорости отключён."
                    : prefix + "Не смог выключить AVAS.";
        }

        // Озвучка
        if (m.startsWith("say16 ->")) {
            return m.contains("set=true") ? "Озвучил фразу в наружный динамик."
                    : "Не смог направить звук на улицу — сказал в салон.";
        }
        if (m.startsWith("say0 ->")) {
            return m.contains("set=true") ? "Озвучил фразу в салон."
                    : "Не смог направить звук в салон.";
        }
        if (m.startsWith("say")) {
            return m.contains("prepared")
                    ? "Озвучил фразу."
                    : "Озвучка не удалась — нет голоса или сети.";
        }

        // Служебные строки диагностики свойств
        if (m.startsWith("carprops:")) return HIDE;

        // ADB
        if (m.startsWith("ADB включён")) return prefix + "Включил ADB для удалённого доступа.";
        if (m.startsWith("ADB: автозапуск выключен"))
            return prefix + "Автозапуск ADB отключён — ADB не включал.";

        // Режим движения
        if (m.startsWith("режим: уже")) return prefix + "Режим движения уже нужный — не менял.";
        if (m.contains("режим:") && m.contains("OK")) {
            Matcher mm = MODE_SET.matcher(m);
            if (mm.find()) return prefix + "Переключил режим движения на «" + modeName(mm.group(1)) + "».";
        }

        // Климат
        if (m.startsWith("климат после брони:")) {
            String v = m.substring(m.indexOf(':') + 1).trim();
            return "Климат после брони: "
                    + ("true".equals(v) ? "включён" : "false".equals(v) ? "выключен" : "нет данных") + ".";
        }
        if (m.startsWith("климат сбили")) return "Климат после брони сбился — включил заново.";
        Matcher cm = CLIMATE.matcher(m);
        if (cm.find()) {
            String was = cm.group(1);
            String temp = cm.group(2).replace(',', '.');
            String tail = " Температура " + temp.replace('.', ',') + " °C.";
            boolean wasOn = "2".equals(was) || "3".equals(was);
            boolean wasOff = "0".equals(was);
            if (m.startsWith("климат контроль"))
                return prefix + "Проверил климат через 6 секунд: " + (wasOff ? "не включился" : "работает") + "." + tail;
            if (wasOff) return prefix + "Климат был выключен — включил." + tail;
            if (wasOn) return prefix + "Климат уже работал — оставил включённым." + tail;
            return prefix + "Включил климат." + tail;
        }
        if (m.startsWith("климат/A/C: ")) {
            String r = m.substring("климат/A/C: ".length())
                    .replace("AUTO уже включён", "AUTO уже был включён")
                    .replace("AUTO вкл", "AUTO включён")
                    .replace("A/C выключен (подтверждено)", "A/C выключен")
                    .replace("A/C включён (подтверждено)", "A/C включён")
                    .replace("(подтверждено)", "").trim();
            if (r.endsWith(";")) r = r.substring(0, r.length() - 1).trim();
            return "Климат: " + r + ".";
        }
        if (m.startsWith("A/C запрещён")) {
            return "Климат: A/C запрещён, повтор климата пропущен.";
        }
        if (m.startsWith("климат: климат:")) return prefix + "Климат: команда отправлена.";

        // Бронь
        Matcher rm = RESERVE_CODE.matcher(m);
        boolean ok = rm.find() && "000000".equals(rm.group(1));
        if (m.startsWith("cancel")) return prefix + (ok ? "Бронь снята." : "Не смог снять бронь.");
        if (m.startsWith("get")) return prefix + "Проверил состояние брони в машине.";
        if (m.startsWith("scheme")) return prefix + "Выбрал схему брони для этой машины.";
        if (m.startsWith("set ")) {
            return prefix + (ok ? "Машина подтвердила бронь." : "Машина отклонила бронь.");
        }
        if (m.startsWith("book") || m.contains("бронь:")) {
            Matcher tm = TIME_HHMM.matcher(m);
            String when = tm.find() ? tm.group(1) : null;
            if (m.contains("API отказал")) {
                return prefix + "Сервис брони не ответил — поставил через меню машины"
                        + (when != null ? " на " + when : "") + ".";
            }
            if (when != null) {
                return prefix + "Бронь подогрева батареи поставлена на " + when + ".";
            }
            return prefix + "Бронь: команда отправлена.";
        }

        Matcher rt = RETRY_AT.matcher(m);
        if (rt.find()) return "Страховка: если бронь не встанет, повторю в " + rt.group(2) + ".";
        Matcher rf = RETRY_FAIL.matcher(m);
        if (rf.find()) return "Бронь не встала — повторю через " + rf.group(1) + " минут.";

        if (m.startsWith("автобронь выключена")) return "Автобронь выключена — бронь не ставил.";
        if (m.startsWith("не смог запустить сервис")) return "Не смог запустить фоновую задачу: " + cut(m, 80);
        if (m.startsWith("не смог поставить будильник")) return "Не смог поставить напоминание о повторе.";
        if (m.startsWith("car_cmd ERR")) return "Ошибка отладочной команды.";
        // Отладочные команды (adb/broadcast) в человеческом журнале не показываем
        if (m.matches("(?i)^(avas0|avas1|avasget|tbscan|tbdiag|tbhw|tbreg|tbp|tb|bt|btsub|btoff|cr|cw|guard|guardoff|guardget|props|adevs|ci|chstatus|evt|evttext|clipcheck|cliptest|doorstate|chglimit|voice|voiceon|voiceoff|voiceout|voiceup|evflags|vol|volset|cs|soc|vc|vcsoc|vcsup)\\b.*")
                || m.startsWith("cr ") || m.startsWith("cw ")
                || m.startsWith("say0 ") || m.startsWith("say16 ")) return HIDE;

        // Страховка: любой незнакомый технический ответ (коды, hex, ok=, ERR)
        // на экран не выпускаем — иначе журнал снова превращается в отладку.
        if (m.startsWith("[")) return HIDE;
        if (m.contains("->")) return HIDE;
        if (m.matches("(?s).*(code=\\S+|ok=(true|false)|size=\\d+|0x[0-9a-fA-F]{4,}"
                + "|area=\\d+|msg=\\S+|err=\\S+|ERR\\b).*")) return HIDE;
        return null;
    }

    private static String modeName(String v) {
        if ("1".equals(v)) return "Обычный";
        if ("2".equals(v)) return "Эко";
        if ("3".equals(v)) return "Спорт";
        return v;
    }

    private static String cut(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n) + "…";
    }
}
