package org.telegram.ui.Components;

import java.util.Calendar;

final class ScheduleClock {
    // Store local wall time, never a timestamp or a repeat interval.
    static int dayOffset(Calendar now, int minutes) {
        Calendar candidate = (Calendar) now.clone();
        for (int day = 0; day <= 2; day++) {
            candidate.setTimeInMillis(now.getTimeInMillis());
            candidate.add(Calendar.DAY_OF_YEAR, day);
            candidate.set(Calendar.HOUR_OF_DAY, minutes / 60);
            candidate.set(Calendar.MINUTE, minutes % 60);
            candidate.set(Calendar.SECOND, 0);
            candidate.set(Calendar.MILLISECOND, 0);
            if (candidate.after(now) && candidate.get(Calendar.HOUR_OF_DAY) * 60 + candidate.get(Calendar.MINUTE) == minutes) {
                return day;
            }
        }
        return 1;
    }
}
