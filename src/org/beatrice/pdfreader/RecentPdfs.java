package org.beatrice.pdfreader;

import android.content.Context;
import android.content.SharedPreferences;
import java.io.File;
import java.util.ArrayList;
import org.json.*;

final class RecentPdfs {
    static final String LEGACY="legacy";
    static final class Entry {
        final String id,name;
        int page;
        Entry(String id,String name,int page){this.id=id;this.name=name;this.page=page;}
    }
    final ArrayList<Entry> entries=new ArrayList<>();
    private final SharedPreferences prefs;
    private final File directory;
    RecentPdfs(Context c,SharedPreferences old){
        directory=c.getFilesDir();prefs=c.getSharedPreferences("recent-pdfs",Context.MODE_PRIVATE);
        try{
            JSONArray array=new JSONArray(prefs.getString("entries","[]"));
            for(int i=0;i<array.length();i++){
                JSONObject o=array.optJSONObject(i);if(o==null)continue;
                String id=o.optString("id");
                if(!LEGACY.equals(id)&&!id.matches("[a-f0-9-]{36}"))continue;
                if(file(id).isFile())entries.add(new Entry(id,o.optString("name","Документ.pdf"),o.optInt("page")));
            }
        }catch(JSONException ignored){}
        if(!prefs.contains("entries")&&file(LEGACY).isFile()){
            entries.add(new Entry(LEGACY,old.getString("name","Документ.pdf"),old.getInt("page",0)));save();
        }
    }
    File file(String id){return new File(directory,LEGACY.equals(id)?"document.pdf":"recent-"+id+".pdf");}
    Entry find(String id){for(Entry e:entries)if(e.id.equals(id))return e;return null;}
    Entry opened(String id,String name,int page){
        Entry old=find(id);if(old!=null)entries.remove(old);
        Entry e=new Entry(id,name,page);entries.add(0,e);save();return e;
    }
    void save(){
        JSONArray a=new JSONArray();
        for(Entry e:entries){try{a.put(new JSONObject().put("id",e.id).put("name",e.name).put("page",e.page));}catch(JSONException ignored){}}
        prefs.edit().putString("entries",a.toString()).apply();
    }
}
