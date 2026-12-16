# Cut parts of a published video

This Android prototype adds multi-segment cuts to Telegram's existing video editor. It is based on DrKLO/Telegram at 4a0740dc2 (13.4.6).

## Before building

The editor and export changes are included in the source tree. The video shortcut for private chats, groups and channels and local restore option are supplied as a separate patch for ChatActivity.java. From the root of this branch, apply it once before building:

```sh
git apply --check channel-video.patch && git apply channel-video.patch
```

The patched ChatActivity.java should have Git blob ID `dceea3f28543fde22989cdc8f5b2a7e67fec506e`.

## Try it

1. Download a video you can edit in a private chat, group or channel. Open its message menu and tap the blue **Cut out a part** below **Edit** to go straight to the cutting panel.
2. For the full editor, choose **Edit** → **Edit this video**, then tap the scissors to open the cutting panel. In channels, use this route to keep or restore a temporary local copy. Android can evict cached copies.
3. Tap **Cut** at the unwanted section. Drag the red handles, then tap ✓. Tap × to cancel a pending edit.
4. Tap **Preview** below the timeline to review the remaining footage. Hold **Cut** for exact times, waveform zoom, undo and redo.
5. Tap the bottom ✓ and check the duration summary before saving. The client renders and uploads a replacement video through the existing message edit flow.

## Review case

Use a disposable 12-second clip with a test card from second 4 to second 7. Remove that interval. Expect 9 seconds with no test card. Compare the message link, caption, reactions, views and audio sync before and after the upload. Repeat with two separate cuts, then undo and redo. Check that cancelling a changed cut restores the previous selection.

The accompanying concept animation illustrates the workflow. It is not a device recording. Server-side post editing still needs end-to-end verification. Use your own Telegram API credentials and the upstream build instructions.
