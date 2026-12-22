package org.kidsphone.agent

import org.json.JSONObject
import java.time.ZonedDateTime
import org.junit.Test

class StudioTest {
    @Test fun singleWinnerAndReturn(){
        val studio=JSONObject("""{
          "version":1,"tags":{"first":["family"],"other":[]},
          "periods":[
            {"id":"2","priority":20,"name":"Morning","days":[1],"start":"06:00","end":"09:00"},
            {"id":"1","priority":10,"name":"Night","days":[7],"start":"20:00","end":"07:00"}
          ],
          "rows":{"everyday":{"messages":"a","optional":"o","settings":"s","contacts":"f"},
            "1":{"optional":"none","messages":"b"},"2":{"background":"bg"}},
          "policies":{"messages":{"a":"approved","b":"off"},"optional":{"o":["org.example.reader"],"none":[]},
             "settings":{"s":["volume"]},"required":{},"background":{"bg":["org.example.reader"]},"contacts":{"f":["family"]}}
        }""")
        fun at(time:String)=JSONObject().put("apps",JSONObject()).projectStudio(studio,ZonedDateTime.parse("2026-01-05T"+time+":00Z"))
        val night=at("05:59")
        check(night.getString("texting")=="off")
        check(night.getJSONObject("apps").getString("org.example.reader")=="block")
        val morning=at("06:00")
        check(morning.getString("texting")=="approved" && morning.getString("currentPeriod")=="Morning")
        check(morning.getJSONObject("apps").getString("org.example.reader")=="hide")
        check(morning.getJSONObject("optionalApps").length()==0)
        check(morning.getJSONObject("contactAudience").length()==1)
        check(morning.getJSONArray("childControls").getString(0)=="volume")
        check(at("09:00").getJSONObject("apps").getString("org.example.reader")=="allow")
    }
}
