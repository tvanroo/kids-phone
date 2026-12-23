package org.kidsphone.agent

import org.junit.Test

class PairingQrTest {
    private val token="a".repeat(41)+"-_"
    private val local="https://home.local:8123"
    private val valid="""{"hosts":["$local"],"ticket":"$token"}"""

    @Test fun preservesEndpointOrder(){
        val (one,code)=parsePairingQr(valid)
        check(one.length()==1 && one.getString(0)==local && code==token)
        val (both,_)=parsePairingQr("""{"ticket":"$token","hosts":["https://[::1]:8123","https://example.org"]}""")
        check(both.length()==2 && both.getString(0)=="https://[::1]:8123" && both.getString(1)=="https://example.org")
    }

    @Test fun rejectsAmbiguousOrIncompleteScans(){
        val cases=listOf("", "{}", valid+valid, valid+" trailing", " ".repeat(4096)+valid,
            valid.replace(token,"short"),valid.replace(token,"=".repeat(43)),
            valid.replace("\"$token\"","1".repeat(43)),
            valid.replace("\"$local\"",""),valid.replace("\"$local\"","null"),
            valid.replace("\"$local\"","\"$local\",\"$local\""),
            valid.replace("\"$local\"","\"$local\",\"https://a.org\",\"https://b.org\""),
            valid.replace("{","""{"hosts":["$local"],"""),
            valid.replace("{","""{"ticket":"$token","""),
            valid.replace("{","""{"repair":true,"""),
            """{"hosts":["$local"]}""","""{"ticket":"$token"}""")
        cases.forEachIndexed { index,raw ->
            check(runCatching { parsePairingQr(raw) }.isFailure) { "Accepted document $index" }
        }
    }

    @Test fun rejectsInvalidOrigins(){
        listOf("http://home.local","https://","https://:8123","https://home:",
            "https://home:0","https://home:65536","https://user@home",
            "$local/path","$local?query","$local#fragment","https://bad host"
        ).forEachIndexed { index,value ->
            check(runCatching { parsePairingQr(valid.replace(local,value)) }.isFailure) {
                "Accepted origin $index"
            }
        }
    }
}
