# Remember a time for each chat

Choose a default local time for new scheduled messages. Each chat has its own setting on this device. You still confirm every message.

## Try it

1. Open Schedule Message in a channel, choose 05:10 and tap **Remember time** below the wheels. The blue lock shows **Saved time 05:10**. Close the picker without sending.
2. Open a group and save 08:30. Go back to the channel. It should still show 05:10. If that minute has passed, check that tomorrow is selected.
3. Choose another time for one message. Close and reopen the picker. The original default should return.
4. Tap the blue lock to forget this chat’s default. The other chat keeps its time.

Private chats and **Set a Reminder** in Saved Messages use the same picker. Repeat settings and existing scheduled messages are independent. No messages are scheduled by tapping the lock.

## Implementation and verification

Based on Telegram for Android at 4a0740dc2. Follow the upstream README with your own Telegram credentials. The feature is included directly in the source. No patch is required.

AlertsCreator stores minutes since midnight in account preferences keyed by user and dialog. ScheduleClock selects the next local date and skips nonexistent times during a daylight saving transition. There is no cross-device sync.

Run the date checks from the project root with a JDK:

```sh
mkdir -p build/schedule-tests
javac -d build/schedule-tests TMessagesProj/src/main/java/org/telegram/ui/Components/ScheduleClock.java tests/schedule/TestClock.java
java -ea -cp build/schedule-tests org.telegram.ui.Components.TestClock
```

Device checks in MSgram Beta covered a channel and Saved Messages, independent times, a temporary override, unlocking and the next-day default. The accompanying animation illustrates the interaction. Group scheduling and cross-account isolation still need device verification.
