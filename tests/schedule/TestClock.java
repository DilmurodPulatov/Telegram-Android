package org.telegram.ui.Components;
import java.util.*;
class TestClock {
 public static void main(String[] args) {
 Calendar c = Calendar.getInstance(TimeZone.getTimeZone("Asia/Tashkent"));
 c.set(2026,11,31,5,10,22);
 for(int i=0;i<1440;i++) if(ScheduleClock.dayOffset(c,i)!=(i<=310?1:0))throw new Error();
 c.set(2026,11,31,23,59,30);
 assert ScheduleClock.dayOffset(c,0)==1;
 c.setTimeZone(TimeZone.getTimeZone("America/New_York"));
 c.set(2026,2,8,1,5,0);
 assert ScheduleClock.dayOffset(c,150)==1;
 System.out.println("1442 passed");
 }
}
