package com.tinnove.polymericservice.bean;

import android.os.Parcel;
import android.os.Parcelable;

/**
 * Совместимый Parcelable для polymeric_service (метод 2205 setReserveTask).
 *
 * <p>Класс нужен только для <b>записи</b> параметра в Parcel: служба читает
 * объект своим собственным классом по имени, которое {@code Parcel.writeValue}
 * кладёт в поток. Поэтому имя класса и вложенного {@code Job}, а также порядок
 * полей зафиксированы протоколом обмена и не могут быть изменены произвольно.
 *
 * <p>Реализация самостоятельная и минимальная: только запись, только те поля,
 * которые передаёт приложение. Чтение (CREATOR) не требуется и не реализовано.
 * Поле {@code timeRepeat} всегда передаётся как {@code null}, поэтому отдельный
 * класс для него не нужен.
 *
 * <p>Используется из {@code ru.q05cloud.app.Reserve}.
 */
public final class DeepalTaskEntity implements Parcelable {

    public int type;
    public int operation;
    public int seq;
    public Job job;

    public DeepalTaskEntity() { }

    @Override
    public int describeContents() {
        return 0;
    }

    @Override
    public void writeToParcel(Parcel out, int flags) {
        out.writeInt(type);
        out.writeInt(operation);
        out.writeInt(seq);
        out.writeTypedObject(job, flags);
    }

    /** Задание брони: те же имена полей и порядок, что ждёт служба. */
    public static final class Job implements Parcelable {

        public int seq;
        public int type;
        public int repeatFlag;
        public long timeOnce;
        public long endTimeOnce;
        public int targetBatteryQua;

        public Job() { }

        @Override
        public int describeContents() {
            return 0;
        }

        @Override
        public void writeToParcel(Parcel out, int flags) {
            out.writeInt(seq);
            out.writeInt(type);
            out.writeInt(repeatFlag);
            out.writeLong(timeOnce);
            out.writeLong(endTimeOnce);
            out.writeInt(targetBatteryQua);
            // Служба ждёт на этом месте Parcelable; приложение его не заполняет.
            out.writeParcelable(null, flags);
        }
    }
}
