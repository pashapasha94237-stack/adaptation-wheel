package ru.pasha.adaptationwheel.core;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.io.StringReader;
import java.util.HashMap;
import java.util.Set;

/** Strict data-only response. It cannot grant stages, protection, damage or commands. */
public record NeuralAdvice(AdaptationProfile profile,int firstSeconds,int stepSeconds,int confidence) {
    public NeuralAdvice {if(profile==null||firstSeconds<3||firstSeconds>600||stepSeconds<5||stepSeconds>300||confidence<0||confidence>95)throw new IllegalArgumentException("Out-of-range neural advice");}
    public StageDurations timings(){return StageDurations.seconds(firstSeconds,firstSeconds+stepSeconds,firstSeconds+stepSeconds*2,firstSeconds+stepSeconds*3,firstSeconds+stepSeconds*4);}
    public static NeuralAdvice parse(String json){
        if(json==null||json.length()>2048)throw new IllegalArgumentException("Oversized neural advice");
        var required=Set.of("profile","firstSeconds","stepSeconds","confidence");
        var fields=new HashMap<String,String>();
        try(var reader=new JsonReader(new StringReader(json))){
            reader.beginObject();
            while(reader.hasNext()){
                String key=reader.nextName();
                if(!required.contains(key) || fields.containsKey(key))throw new IllegalArgumentException("Unexpected advice fields");
                boolean profile=key.equals("profile");
                if(reader.peek()!=(profile?JsonToken.STRING:JsonToken.NUMBER))throw new IllegalArgumentException("Invalid advice field type");
                String value=reader.nextString();
                if(!profile&&!value.matches("[0-9]{1,4}"))throw new IllegalArgumentException("Invalid advice integer");
                fields.put(key,value);
            }
            reader.endObject();
            if(reader.peek()!=JsonToken.END_DOCUMENT || fields.size()!=required.size())throw new IllegalArgumentException("Incomplete advice");
        }catch(IOException|IllegalStateException malformed){
            throw new IllegalArgumentException("Invalid neural advice",malformed);
        }
        return new NeuralAdvice(AdaptationProfile.valueOf(fields.get("profile")),Integer.parseInt(fields.get("firstSeconds")),
                Integer.parseInt(fields.get("stepSeconds")),Integer.parseInt(fields.get("confidence")));
    }
}
