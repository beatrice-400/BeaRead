package org.beatrice.pdfreader;

import android.app.*;
import android.content.*;
import android.content.res.Configuration;
import android.content.pm.ActivityInfo;
import android.database.Cursor;
import android.graphics.*;
import android.net.Uri;
import android.os.*;
import android.provider.OpenableColumns;
import android.text.TextUtils;
import android.view.*;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import io.legere.pdfiumandroid.*;
import io.legere.pdfiumandroid.api.Size;
import java.io.*;
import java.util.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class ReaderActivity extends Activity implements TileReader.Host {
    private static final int OPEN=42, BG=0xff161e2d, FG=0xffe5edf8;
    private final ExecutorService io=Executors.newSingleThreadExecutor();
    private final Handler ui=new Handler(Looper.getMainLooper());
    private HandlerThread renderThread;
    private Handler work;
    private TileReader view;
    private LinearLayout root, toolbar, findbar, recentList, controls;
    private FrameLayout reader;
    private View home;
    private TextView pages, result;
    private ProgressBar progress;
    private EditText query;
    private RecentPdfs recents;
    private RecentPdfs.Entry current;
    private volatile int session, searchToken, selectionToken;
    private volatile boolean closed;
    private PdfiumCore core;
    private PdfDocument doc; // worker thread only
    private String title="";
    private boolean opening;
    private final ArrayList<TileReader.Mark> hits=new ArrayList<>();
    private int hitIndex=-1;

    private int loggedLevel;

    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);
        renderThread=new HandlerThread("PDF engine",android.os.Process.THREAD_PRIORITY_BACKGROUND);
        renderThread.start();work=new Handler(renderThread.getLooper());
        recents=new RecentPdfs(this,getPreferences(0));
        getWindow().setStatusBarColor(BG);getWindow().setNavigationBarColor(BG);
        root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(BG);
        reader=new FrameLayout(this);root.addView(reader,new LinearLayout.LayoutParams(-1,0,1));
        view=new TileReader(this,this);reader.addView(view,new FrameLayout.LayoutParams(-1,-1));
        controls=new LinearLayout(this);controls.setOrientation(LinearLayout.VERTICAL);controls.setBackgroundColor(BG);
        controls.setElevation(dp(4));reader.addView(controls,new FrameLayout.LayoutParams(-1,-2,Gravity.TOP));
        toolbar=row();icon(ControlIcon.Kind.BACK,"На главный экран",v->showHome());
        pages=label("",13);pages.setGravity(Gravity.CENTER);toolbar.addView(pages,new LinearLayout.LayoutParams(0,dp(48),1));pages.setOnClickListener(v->jumpDialog());
        icon(ControlIcon.Kind.SEARCH,"Поиск по тексту",v->toggleFind());
        icon(ControlIcon.Kind.WIDTH,"По ширине",v->view.fit(false,view.pageNow()));
        icon(ControlIcon.Kind.HEIGHT,"По высоте",v->view.fit(true,view.pageNow()));
        icon(ControlIcon.Kind.ROTATE,"Повернуть экран",v->rotate());
        buildSearch();
        view.setContentDescription("Страница PDF. Нажми, чтобы показать или скрыть панель");
        progress=new ProgressBar(this);LinearLayout.LayoutParams pp=new LinearLayout.LayoutParams(dp(28),dp(28));pp.gravity=Gravity.CENTER_HORIZONTAL;root.addView(progress,pp);progress.setVisibility(View.GONE);
        buildHome();
        if(Build.VERSION.SDK_INT>=35){
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((v,insets)->{Insets safe=insets.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.displayCutout()|WindowInsets.Type.ime());v.setPadding(safe.left,safe.top,safe.right,safe.bottom);return WindowInsets.CONSUMED;});
        }
        setContentView(root);
        showHome();
        Uri data=getIntent().getData();
        if(saved==null&&data!=null)importFile(data);
        else if(saved!=null){RecentPdfs.Entry e=recents.find(saved.getString("reading"));if(e!=null)openRecent(e);}
    }
    @Override protected void onSaveInstanceState(Bundle state){super.onSaveInstanceState(state);if(current!=null)state.putString("reading",current.id);}
    private int dp(float n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private LinearLayout row(){LinearLayout l=new LinearLayout(this);l.setGravity(Gravity.CENTER_VERTICAL);l.setClickable(true);controls.addView(l,new LinearLayout.LayoutParams(-1,-2));return l;}
    private TextView label(String s,int size){TextView t=new TextView(this);t.setText(s);t.setTextSize(size);t.setTextColor(FG);return t;}
    private Button button(LinearLayout parent,String text,String description,View.OnClickListener click){
        Button b=new Button(this,null,android.R.attr.borderlessButtonStyle);b.setAllCaps(false);b.setText(text);b.setTextColor(FG);b.setTextSize(15);b.setMinWidth(dp(44));b.setMinimumWidth(dp(44));b.setPadding(dp(9),0,dp(9),0);b.setContentDescription(description);b.setOnClickListener(click);parent.addView(b,new LinearLayout.LayoutParams(-2,dp(52)));return b;
    }
    private void icon(ControlIcon.Kind kind,String description,View.OnClickListener action){
        ImageButton b=new ImageButton(this,null,android.R.attr.borderlessButtonStyle);b.setImageDrawable(new ControlIcon(kind));b.setScaleType(ImageView.ScaleType.FIT_CENTER);b.setPadding(dp(12),dp(12),dp(12),dp(12));b.setContentDescription(description);if(Build.VERSION.SDK_INT>=26)b.setTooltipText(description);b.setOnClickListener(action);toolbar.addView(b,new LinearLayout.LayoutParams(dp(48),dp(48)));
    }
    private void buildHome(){
        LinearLayout panel=new LinearLayout(this);panel.setOrientation(LinearLayout.VERTICAL);panel.setPadding(dp(20),dp(16),dp(20),dp(8));home=panel;root.addView(home,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout header=new LinearLayout(this);header.setGravity(Gravity.CENTER_VERTICAL);panel.addView(header,new LinearLayout.LayoutParams(-1,-2));
        TextView heading=label("Недавние PDF",24);heading.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));header.addView(heading,new LinearLayout.LayoutParams(0,-2,1));
        Button open=button(header,"+  Открыть","Открыть PDF",v->pick());open.setTextColor(0xff12243e);open.setPadding(dp(16),0,dp(16),0);open.setLayoutParams(new LinearLayout.LayoutParams(-2,dp(48)));open.setBackground(cardBackground(0xffa9ccff,24,true));
        ScrollView scroll=new ScrollView(this);LinearLayout.LayoutParams scrollParams=new LinearLayout.LayoutParams(-1,0,1);scrollParams.topMargin=dp(16);panel.addView(scroll,scrollParams);
        recentList=new LinearLayout(this);recentList.setOrientation(LinearLayout.VERTICAL);scroll.addView(recentList);
    }
    private android.graphics.drawable.Drawable cardBackground(int color,int radius,boolean ripple){
        android.graphics.drawable.GradientDrawable shape=new android.graphics.drawable.GradientDrawable();shape.setColor(color);shape.setCornerRadius(dp(radius));
        return ripple?new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x337caeff),shape,null):shape;
    }
    private View recentCard(RecentPdfs.Entry e){
        LinearLayout card=new LinearLayout(this);card.setGravity(Gravity.CENTER_VERTICAL);card.setPadding(dp(12),dp(12),dp(12),dp(12));card.setBackground(cardBackground(0xff222e42,16,true));
        TextView badge=label("PDF",11);badge.setTypeface(Typeface.DEFAULT_BOLD);badge.setGravity(Gravity.CENTER);badge.setTextColor(0xffb9d8ff);badge.setBackground(cardBackground(0xff344b6d,11,false));card.addView(badge,new LinearLayout.LayoutParams(dp(48),dp(48)));badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout details=new LinearLayout(this);details.setOrientation(LinearLayout.VERTICAL);LinearLayout.LayoutParams detailLayout=new LinearLayout.LayoutParams(0,-2,1);detailLayout.setMarginStart(dp(12));card.addView(details,detailLayout);
        TextView title=label(e.name,16);title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));title.setMaxLines(2);title.setEllipsize(TextUtils.TruncateAt.END);details.addView(title);
        TextView page=label("Страница "+(e.page+1),13);page.setTextColor(0xffaebed6);page.setPadding(0,dp(3),0,0);details.addView(page);
        TextView arrow=label("›",24);arrow.setTextColor(0xffaebed6);arrow.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);arrow.setPadding(dp(8),0,0,0);card.addView(arrow);
        card.setFocusable(true);card.setOnClickListener(v->openRecent(e));return card;
    }
    private void showHome(){
        if(opening)return;
        if(current!=null){
            current=null;++session;++selectionToken;hideFind();view.document(new float[0],new float[0],0);
            work.post(()->{if(doc!=null){doc.close();doc=null;}});
        }
        reader.setVisibility(View.GONE);home.setVisibility(View.VISIBLE);
        recentList.removeAllViews();
        if(recents.entries.isEmpty()){TextView empty=label("Открытые документы появятся здесь",15);empty.setPadding(0,dp(20),0,0);recentList.addView(empty);}
        for(RecentPdfs.Entry e:recents.entries){
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(8);recentList.addView(recentCard(e),lp);
        }
    }
    private void openRecent(RecentPdfs.Entry e){if(!opening)open(recents.file(e.id),e.id,e.name,e.page,null,false);}
    @Override public void toggleControls(){
        boolean showing=controls.getVisibility()==View.VISIBLE;
        if(showing&&findbar.getVisibility()==View.VISIBLE)hideFind();
        controls.setVisibility(showing?View.GONE:View.VISIBLE);
    }
    @Override public void onBackPressed(){if(findbar.getVisibility()==View.VISIBLE)hideFind();else if(current!=null)showHome();else super.onBackPressed();}
    private void buildSearch(){
        findbar=row();findbar.setVisibility(View.GONE);query=new EditText(this);query.setSingleLine();query.setTextColor(FG);query.setHintTextColor(0xffa9b8cc);query.setHint("Найти в документе");query.setTextSize(15);query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);findbar.addView(query,new LinearLayout.LayoutParams(0,-2,1));
        result=label("",13);findbar.addView(result);
        button(findbar,"‹","Предыдущее совпадение",v->moveHit(-1));button(findbar,"›","Следующее совпадение",v->moveHit(1));button(findbar,"×","Закрыть поиск",v->hideFind());
        query.setOnEditorActionListener((v,id,e)->{if(hitIndex>=0)moveHit(1);else beginSearch();hideKeyboard();return true;});
        query.addTextChangedListener(new android.text.TextWatcher(){public void beforeTextChanged(CharSequence s,int start,int count,int after){}public void onTextChanged(CharSequence s,int start,int before,int count){++searchToken;ui.removeCallbacks(searchLater);ui.postDelayed(searchLater,250);}public void afterTextChanged(android.text.Editable e){}});
    }
    private final Runnable searchLater=this::beginSearch;
    private void toggleFind(){if(findbar.getVisibility()==View.VISIBLE){hideFind();return;}findbar.setVisibility(View.VISIBLE);query.requestFocus();query.post(()->((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).showSoftInput(query,InputMethodManager.SHOW_IMPLICIT));}
    private void hideKeyboard(){((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(query.getWindowToken(),0);}
    private void hideFind(){hideKeyboard();findbar.setVisibility(View.GONE);query.setText("");ui.removeCallbacks(searchLater);searchToken++;hits.clear();hitIndex=-1;view.highlight(Collections.emptyList(),null);}
    private void rotate(){boolean landscape=getResources().getConfiguration().orientation==Configuration.ORIENTATION_LANDSCAPE;setRequestedOrientation(landscape?ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT:ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);}
    private void jumpDialog(){if(view.count()==0)return;EditText n=new EditText(this);n.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);n.setHint("1–"+view.count());new AlertDialog.Builder(this).setTitle("Номер страницы").setView(n).setNegativeButton("Отмена",null).setPositiveButton("Перейти",(d,w)->{try{int p=Integer.parseInt(n.getText().toString());if(p>=1&&p<=view.count())view.jump(p-1);}catch(NumberFormatException ignored){}}).show();}
    private void pick(){if(!opening)startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf").addCategory(Intent.CATEGORY_OPENABLE),OPEN);}
    @Override protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);if(request==OPEN&&result==RESULT_OK&&data!=null&&data.getData()!=null)importFile(data.getData());}
    @Override protected void onNewIntent(Intent i){super.onNewIntent(i);if(i.getData()!=null)importFile(i.getData());}
    private String displayName(Uri u){try(Cursor cursor=getContentResolver().query(u,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){if(cursor!=null&&cursor.moveToFirst()&&cursor.getString(0)!=null)return cursor.getString(0);}catch(RuntimeException ignored){}return "Документ.pdf";}
    private void importFile(Uri uri){
        if(opening||!"content".equals(uri.getScheme()))return;
        String id=UUID.nameUUIDFromBytes(uri.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
        RecentPdfs.Entry known=recents.find(id);int start=known==null?0:known.page;
        opening=true;busy(true);
        io.execute(()->{
            File temp=null;String filename=displayName(uri);
            try{temp=File.createTempFile("import-",".pdf",getFilesDir());try(InputStream in=getContentResolver().openInputStream(uri);OutputStream out=new FileOutputStream(temp)){
                if(in==null)throw new IOException();byte[] buffer=new byte[65536];for(int n;(n=in.read(buffer))!=-1;)out.write(buffer,0,n);
            } final File f=temp; ui.post(()->{if(closed)f.delete();else open(f,id,filename,start,null,true);});}
            catch(Exception e){if(temp!=null)temp.delete();ui.post(()->error("Не удалось прочитать файл"));}
        });
    }
    private void busy(boolean on){progress.setVisibility(on?View.VISIBLE:View.GONE);}
    private void error(String message){if(closed)return;opening=false;busy(false);Toast.makeText(this,message,Toast.LENGTH_LONG).show();}
    private void open(File file,String id,String filename,int page,String password,boolean fresh){
        opening=true;busy(true);
        work.post(()->{
            PdfDocument next=null;ParcelFileDescriptor fd=null;
            try{
                if(closed){if(fresh)file.delete();return;}
                if(core==null)core=new PdfiumCore();
                fd=ParcelFileDescriptor.open(file,ParcelFileDescriptor.MODE_READ_ONLY);
                next=core.newDocument(fd,password);fd=null;
                int count=next.getPageCount();if(count<1||count>200000)throw new IOException("Invalid page count");
                int start=Math.max(0,Math.min(count-1,page));Size first=next.getPageSize(start,72);
                float[] w=new float[count],h=new float[count];
                Arrays.fill(w,Math.max(1,first.getWidth()));Arrays.fill(h,Math.max(1,first.getHeight()));
                for(int k=Math.max(0,start-2);k<Math.min(count,start+5);k++){Size s=next.getPageSize(k,72);w[k]=Math.max(1,s.getWidth());h[k]=Math.max(1,s.getHeight());}
                if(fresh)android.system.Os.rename(file.getAbsolutePath(),recents.file(id).getAbsolutePath());
                int active=++session; searchToken++;selectionToken++;
                if(doc!=null)doc.close();doc=next;next=null;loggedLevel=0;
                ui.post(()->{if(closed||active!=session)return;opening=false;busy(false);title=filename;current=recents.opened(id,filename,start);hideFind();home.setVisibility(View.GONE);controls.setVisibility(View.VISIBLE);reader.setVisibility(View.VISIBLE);view.document(w,h,start);});
                loadDimensions(active,0,count);
            }catch(Exception | LinkageError e){
                android.util.Log.e("NativeReader","Open failed",e);
                boolean pw=e.getClass().getSimpleName().toLowerCase(Locale.ROOT).contains("password");
                if(pw)ui.post(()->password(file,id,filename,page,fresh));else{if(fresh)file.delete();ui.post(()->error("Не удалось открыть PDF"));}
            }finally{if(next!=null)next.close();if(fd!=null)try{fd.close();}catch(IOException ignored){}}
        });
    }
    private void password(File f,String id,String title,int page,boolean fresh){if(closed){if(fresh)f.delete();return;}busy(false);EditText p=new EditText(this);p.setInputType(129);Runnable cancel=()->{if(fresh)f.delete();error("Для PDF нужен пароль");};new AlertDialog.Builder(this).setTitle("Пароль PDF").setView(p).setNegativeButton("Отмена",(d,w)->cancel.run()).setOnCancelListener(d->cancel.run()).setPositiveButton("Открыть",(d,w)->open(f,id,title,page,p.getText().toString(),fresh)).show();}
    private void loadDimensions(int active,int start,int count){
        if(active!=session||doc==null||start>=count||closed)return;
        work.postDelayed(()->{if(active!=session||closed)return;int n=Math.min(24,count-start);float[] w=new float[n],h=new float[n];
            try{for(int i=0;i<n;i++){Size s=doc.getPageSize(start+i,72);w[i]=Math.max(1,s.getWidth());h[i]=Math.max(1,s.getHeight());}}
            catch(RuntimeException e){return;}
            ui.post(()->{if(active==session&&!closed)view.dimensions(start,w,h);});loadDimensions(active,start+n,count);
        },25);
    }
    @Override public void render(TileReader.Request r){
        int active=session;work.postAtFrontOfQueue(()->{
            if(active!=session||doc==null||closed)return;Bitmap bitmap=null;
            try(PdfPage p=doc.openPage(r.page)){
                bitmap=Bitmap.createBitmap(r.w,r.h,Bitmap.Config.ARGB_8888);bitmap.eraseColor(Color.WHITE);
                p.renderPageBitmap(bitmap,-r.x,-r.y,r.fullW,r.fullH,true,false,Color.WHITE,Color.WHITE);
                if(r.level>loggedLevel){loggedLevel=r.level;android.util.Log.i("NativeReader","Sharp tile level="+r.level);}
            }catch(RuntimeException | OutOfMemoryError e){android.util.Log.e("NativeReader","Tile failed",e);if(bitmap!=null)bitmap.recycle();bitmap=null;}
            Bitmap rendered=bitmap;ui.post(()->{if(active==session&&!closed)view.rendered(r,rendered);else if(rendered!=null)rendered.recycle();});
        });
    }
    @Override public void pageChanged(int page){pages.setText((page+1)+" / "+view.count());pages.setContentDescription("Страница "+(page+1)+" из "+view.count());if(current!=null&&current.page!=page){current.page=page;recents.save();}}
    private void beginSearch(){
        int token=++searchToken,active=session;
        String q=query.getText().toString().trim();hits.clear();hitIndex=-1;view.highlight(Collections.emptyList(),null);result.setText(q.isEmpty()?"":"…");
        if(!q.isEmpty()&&view.count()>0&&findbar.getVisibility()==View.VISIBLE)searchPage(active,token,0,view.count(),q);
    }
    private void searchPage(int active,int token,int num,int count,String q){
        work.post(()->{
            if(token!=searchToken||active!=session||closed||doc==null)return;
            ArrayList<TileReader.Mark> found=new ArrayList<>();
            try(PdfPage p=doc.openPage(num);PdfTextPage text=p.openTextPage();FindResult m=text.findStart(q,Collections.emptySet(),0)){
                for(int k=0;k<200&&m.findNext();k++){int a=m.getSchResultIndex(),b=a+m.getSchCount();found.add(mark(num,p,text,a,b,null));}
            }catch(RuntimeException ignored){}
            ui.post(()->{if(token!=searchToken||active!=session||closed)return;hits.addAll(found);if(hitIndex<0&&!hits.isEmpty())moveHit(1);else { updateHitCount(num+1<count);if(hitIndex>=0)view.updateMatches(new ArrayList<>(hits)); }});
            if(num+1<count)searchPage(active,token,num+1,count,q);
        });
    }
    private void updateHitCount(boolean scanning){result.setText(hits.isEmpty()?(scanning?"…":"0"):(hitIndex+1)+" / "+hits.size());}
    private void moveHit(int d){if(hits.isEmpty())return;hitIndex=(hitIndex+d+hits.size())%hits.size();updateHitCount(false);view.highlight(new ArrayList<>(hits),hits.get(hitIndex));}
    private TileReader.Mark mark(int page,PdfPage p,PdfTextPage t,int a,int b,String string){
        int rw=p.getPageWidthPoint()*4,rh=p.getPageHeightPoint()*4;ArrayList<RectF> rects=new ArrayList<>();int n=t.textPageCountRects(a,b-a);
        for(int j=0;j<n;j++){
            RectF orig=t.textPageGetRect(j);if(orig==null)continue;
            Rect dev=p.mapRectToDevice(0,0,rw,rh,0,orig);dev.sort();rects.add(new RectF(dev.left/4f,dev.top/4f,dev.right/4f,dev.bottom/4f));
        }return new TileReader.Mark(page,a,b,string,rects);
    }
    @Override public void select(int page,float x,float y,boolean extend){
        TileReader.Mark old=view.selection();if(extend&&(old==null||old.page!=page))return;
        int token=++selectionToken,active=session;work.post(()->{
            if(token!=selectionToken||active!=session||closed||doc==null)return;
            try(PdfPage p=doc.openPage(page);PdfTextPage t=p.openTextPage()){
                PointF pos=p.mapDeviceCoordsToPage(0,0,p.getPageWidthPoint()*4,p.getPageHeightPoint()*4,0,Math.round(x*4),Math.round(y*4));
                int i=t.textPageGetCharIndexAtPos(pos.x,pos.y,8,8),n=t.textPageCountChars();if(i<0||i>=n)return;
                int a=extend?Math.min(old.from,i):i,b=i+1;
                if(!extend){while(a>0&&Character.isLetterOrDigit(t.textPageGetUnicode(a-1)))a--;while(b<n&&Character.isLetterOrDigit(t.textPageGetUnicode(b)))b++;}
                TileReader.Mark mark=mark(page,p,t,a,b,t.textPageGetText(a,b-a));
                ui.post(()->{if(token==selectionToken&&active==session&&!closed)view.selected(mark);});
            }catch(RuntimeException ignored){}
        });
    }
    @Override public void copy(String s){((android.content.ClipboardManager)getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText(title,s));}
    @Override protected void onDestroy(){closed=true;ui.removeCallbacksAndMessages(null);io.shutdown();work.post(()->{if(doc!=null){doc.close();doc=null;}renderThread.quitSafely();});super.onDestroy();}
}
