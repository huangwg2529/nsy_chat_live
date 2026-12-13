package local.replive.replay;

import android.app.Instrumentation;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

final class ReplayRoomLayoutInstrumentTests {
    private final Instrumentation runner;
    private int checks;
    ReplayRoomLayoutInstrumentTests(Instrumentation runner) { this.runner = runner; }

    int run() {
        Throwable[] failure = {null};
        runner.runOnMainSync(() -> {
            try {
                ReplayRoomRow held=new ReplayRoomRow(runner.getTargetContext()),neighbor=new ReplayRoomRow(runner.getTargetContext());
                check(color(held)==0xffffffff,"normal room background is white");
                held.setPressed(true);check(color(held)==0xfff0f0f0,"held room uses original black-alpha-15 composited over white");
                check(color(neighbor)==0xffffffff,"pressing a room does not change another row's drawable");
                held.setPressed(false);check(color(held)==0xffffffff,"release or cancellation restores white");
                held.setSelected(true);check(color(held)==0xffffffff,"selection does not leave a permanent system highlight");
                held.setActivated(true);check(color(held)==0xffffffff,"activation does not replace the original press-only state");
                held.setPressed(true);check(color(held)==0xfff0f0f0,"press feedback still works after selection state changes");
                for (int contentHeight : new int[]{191,192,193,206}) {
                    ReplayRoomRow row = new ReplayRoomRow(runner.getTargetContext());
                    row.setGravity(Gravity.CENTER_VERTICAL); row.setBaselineAligned(false); row.setPadding(16,12,16,12);
                    View portrait = new View(runner.getTargetContext()), title = new View(runner.getTargetContext());
                    row.addView(portrait,new LinearLayout.LayoutParams(48,contentHeight));
                    row.addView(title,new LinearLayout.LayoutParams(100,87));
                    measure(row,800,View.MeasureSpec.AT_MOST,1000);
                    check(row.getHeight()==contentHeight+24,"row preserves vertical padding and tallest content");
                    check(title.getTop()==12+Math.round((contentHeight-87)/2f),"row uses Compose half-pixel rounding");
                    check(portrait.getTop()==12 && title.getLeft()==64,"vertical alignment does not move horizontal anchors");
                    measure(row,801,View.MeasureSpec.AT_MOST,1000);
                    check(title.getTop()==12+Math.round((contentHeight-87)/2f),"repeated layout does not accumulate an offset");
                }
                for(int contentHeight:new int[]{62,206}) {
                    ReplayRoomRow row=new ReplayRoomRow(runner.getTargetContext()); row.setPadding(16,12,16,12);row.setGravity(Gravity.CENTER_VERTICAL);row.setBaselineAligned(false);
                    View portrait=new View(runner.getTargetContext());LinearLayout right=new LinearLayout(runner.getTargetContext());right.setMinimumHeight(contentHeight);
                    row.addView(portrait,new LinearLayout.LayoutParams(48,192));row.addView(right,new LinearLayout.LayoutParams(40,-1));
                    measure(row,800,View.MeasureSpec.AT_MOST,1000);
                    check(row.getHeight()==Math.max(192,contentHeight)+24,"stretching right column contributes its intrinsic height");
                    check(right.getHeight()==row.getHeight()-24 && right.getTop()==12,"right column fills the measured row from its top edge");
                    check(right.getLayoutParams().height==-1,"measurement preserves the right column layout contract");
                }
                for(int contentWidth:new int[]{26,50,250}) for(int contentHeight:new int[]{74,75}) {
                    ReplayBadge badge=new ReplayBadge(runner.getTargetContext()); badge.setMinimumWidth(96); badge.setPadding(32,0,32,0);
                    View label=new View(runner.getTargetContext());badge.addView(label,new FrameLayout.LayoutParams(contentWidth,contentHeight));
                    measure(badge,800,View.MeasureSpec.EXACTLY,96);
                    check(badge.getWidth()==Math.max(96,contentWidth+64),"badge grows with its full count and retains minimum width");
                    check(label.getLeft()==32+Math.round((badge.getWidth()-64-contentWidth)/2f),"badge count is horizontally centered");
                    check(label.getTop()==Math.round((96-contentHeight)/2f),"badge count uses Compose vertical rounding");
                    check(label.getRight()<=badge.getWidth()-32 && label.getBottom()<=96,"count fits inside its badge padding");
                }
            } catch(Throwable error) {failure[0]=error;}
        });
        if(failure[0]!=null)throw new AssertionError(failure[0]);
        return checks;
    }
    private static int color(View view) {
        android.graphics.Bitmap image=android.graphics.Bitmap.createBitmap(8,8,android.graphics.Bitmap.Config.ARGB_8888);
        try {android.graphics.drawable.Drawable background=view.getBackground();background.setBounds(0,0,8,8);background.draw(new android.graphics.Canvas(image));return image.getPixel(4,4);}finally{image.recycle();}
    }
    private static void measure(View view,int maxWidth,int heightMode,int height) {
        view.measure(View.MeasureSpec.makeMeasureSpec(maxWidth,View.MeasureSpec.AT_MOST),View.MeasureSpec.makeMeasureSpec(height,heightMode));
        view.layout(0,0,view.getMeasuredWidth(),view.getMeasuredHeight());
    }
    private void check(boolean condition,String message) {if(!condition)throw new AssertionError(message);checks++;}
}
