package org.telegram.ui.Components;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.*;
import android.widget.*;
import java.util.Locale;
import static org.telegram.messenger.AndroidUtilities.dp;
import org.telegram.ui.Stories.recorder.FfmpegAudioWaveformLoader;

final class CutPanel extends View {
    final VideoTimelinePlayView owner;
    final long duration;
    final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    final short[] levels = new short[4000];
    int loaded, peak = 1;
    float zoom = 1, offset, last;
    int drag;
    final ScaleGestureDetector pinch;
    final EditText start, end;
    final TextView status;
    final AlertDialog dialog;
    FfmpegAudioWaveformLoader loader;
    static String time(long ms) {
        return String.format(Locale.US, "%02d:%02d.%03d", ms/60000, ms/1000%60, ms%1000);
    }
    long parse(EditText field) {
        String[] parts = field.getText().toString().trim().split(":", -1);
        if (parts.length != 2 || !parts[0].matches("[0-9]{1,6}") || !parts[1].matches("[0-5]?[0-9](\\.[0-9]{1,3})?")) return -1;
        return Long.parseLong(parts[0])*60000 + Math.round(Double.parseDouble(parts[1])*1000);
    }
    EditText field(Context context, String name) {
        EditText e = new EditText(context);
        e.setSingleLine(true);
        e.setSelectAllOnFocus(true);
        e.setTextSize(16);
        e.setContentDescription(name);
        e.setKeyListener(android.text.method.DigitsKeyListener.getInstance("0123456789:."));
        e.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int a,int b,int c){}
            public void onTextChanged(CharSequence s,int a,int b,int c){}
            public void afterTextChanged(android.text.Editable s){ invalidate(); }
        });
        return e;
    }
    Button action(LinearLayout row,String title,Runnable task) {
        Button b = new Button(getContext());
        b.setAllCaps(false);
        b.setText(title);
        b.setTextSize(13);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(0,0,0,0);
        b.setOnClickListener(v -> task.run());
        row.addView(b,new LinearLayout.LayoutParams(0,dp(48),1));
        return b;
    }
    CutPanel(VideoTimelinePlayView view, String path, long length, Runnable preview) {
        super(view.getContext());
        owner = view;
        duration = length;
        Context c = getContext();
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16),dp(8),dp(16),dp(8));
        status = new TextView(c);
        box.addView(status);
        box.addView(this,new LinearLayout.LayoutParams(-1,dp(100)));
        TextView hint = new TextView(c);
        hint.setText("Pinch to zoom · Drag to scroll\nStart / End  (mm:ss.SSS)");
        box.addView(hint);
        LinearLayout fields = new LinearLayout(c);
        start = field(c,"Start");
        end = field(c,"End");
        fields.addView(start,new LinearLayout.LayoutParams(0,-2,1));
        fields.addView(end,new LinearLayout.LayoutParams(0,-2,1));
        box.addView(fields);
        LinearLayout row = new LinearLayout(c);
        box.addView(row);
        ScrollView scroll = new ScrollView(c);
        scroll.addView(box);
        dialog = new AlertDialog.Builder(c).setTitle("Video cuts").setView(scroll)
            .setNegativeButton("Close",null).setPositiveButton("Apply",null).create();
        Button undo = action(row,"Undo",()->{owner.history(false); refresh();});
        Button redo = action(row,"Redo",()->{owner.history(true); refresh();});
        action(row,"Reset cuts",()->{owner.resetEdits();refresh();});
        action(row,"Preview",()->{if(apply()){dialog.dismiss(); preview.run();}});
        dialog.setOnDismissListener(d->{if(loader!=null)loader.destroy();});
        pinch = new ScaleGestureDetector(c,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
            public boolean onScale(ScaleGestureDetector detector){
                float pos = detector.getFocusX()/Math.max(1,getWidth());
                float focus = offset + pos/zoom;
                zoom = Math.max(1, Math.min(Math.max(1,duration/1000f), zoom*detector.getScaleFactor()));
                move(focus-pos/zoom);
                return true;
            }
        });
        refresh();
        dialog.show();
        dialog.getButton(-1).setOnClickListener(v->{if(apply())dialog.dismiss();});
        if (path != null && duration >= 1000) {
            loader = new FfmpegAudioWaveformLoader(path,levels.length,(data,len)->{
                if (!dialog.isShowing()) return;
                for(int i=0;i<Math.min(len,data.length)&&loaded<levels.length;i++){
                    peak=Math.max(peak,data[i]);
                    levels[loaded++]=data[i];
                }
                invalidate();
            });
        }
    }
    void refresh(){
        float[] r = owner.selectedRange();
        start.setText(r==null?"":time(Math.round(r[0]*duration)));
        end.setText(r==null?"":time(Math.round(r[1]*duration)));
        status.setText(owner.summary());
        zoom=1;
        move(0);
    }
    boolean apply(){
        if(start.length()==0 && end.length()==0 && owner.selectedRange()==null)return true;
        long a=parse(start), b=parse(end);
        if(a<0 || b>duration || b-a<200 || !owner.applyTimes(a,b)){
            status.setText("Check times. Keep cuts separate and leave at least 0.2 s of video.");
            return false;
        }
        return true;
    }
    void move(float x){ offset=Math.max(0,Math.min(x,1-1/zoom)); invalidate(); }
    float x(long ms){return (ms/(float)duration-offset)*zoom*getWidth();}
    protected void onDraw(Canvas canvas){
        int w=getWidth(), h=getHeight();
        canvas.drawColor(0xff20242c);
        paint.setColor(0xffb9c6d3);
        paint.setStrokeWidth(dp(1));
        for(int i=0;i<loaded;i++){
            float pos=(i/(float)levels.length-offset)*w*zoom;
            if(pos<0||pos>w)continue;
            float amp=dp(1)+dp(26)*levels[i]/(float)peak;
            canvas.drawLine(pos,h/2f-amp,pos,h/2f+amp,paint);
        }
        for(float[] r:owner.savedRanges()){
            paint.setColor(0x88ffffff);
            canvas.drawRect(x(Math.round(r[0]*duration)),0,x(Math.round(r[1]*duration)),h,paint);
        }
        long a=parse(start), b=parse(end);
        if(a>=0 && b>a){
            paint.setColor(0x77ed1744);
            canvas.drawRect(x(a),0,x(b),h,paint);
            paint.setColor(0xffff3056);
            paint.setStrokeWidth(dp(3));
            canvas.drawLine(x(a),0,x(a),h,paint);
            canvas.drawLine(x(b),0,x(b),h,paint);
        }
        paint.setTextSize(dp(11));
        paint.setColor(0xffffffff);
        canvas.drawText(time(Math.round(offset*duration)),dp(4),dp(14),paint);
        String right=time(Math.round((offset+1/zoom)*duration));
        canvas.drawText(right,w-paint.measureText(right)-dp(4),dp(14),paint);
        canvas.drawText(String.format(Locale.US,"%.1f×",zoom),dp(4),h-dp(5),paint);
    }
    public boolean onTouchEvent(MotionEvent e){
        getParent().requestDisallowInterceptTouchEvent(true);
        pinch.onTouchEvent(e);
        float p=e.getX();
        if(e.getPointerCount()>1){drag=-1;return true;}
        if(e.getActionMasked()==MotionEvent.ACTION_DOWN){
            float a=Math.abs(x(parse(start))-p),b=Math.abs(x(parse(end))-p);
            drag=start.length()==0||Math.min(a,b)>dp(18)?0:a<b?1:2;
        }else if(e.getActionMasked()==MotionEvent.ACTION_MOVE){
            if(drag==0)move(offset+(last-p)/getWidth()/zoom);
            if(drag>0)(drag==1?start:end).setText(time(Math.max(0,Math.min(duration,Math.round((offset+p/getWidth()/zoom)*duration)))));
        }
        last=p;
        return true;
    }
}
