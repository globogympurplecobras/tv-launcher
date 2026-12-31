package uk.jon.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class TonightLogicTest {
    private fun ck(name: String, got: Any?, want: Any?) = assertEquals(name, want, got)

    @Test fun sums() {
        ck("tally",tally(listOf(0,2,2),3),Tally(listOf(1,0,2),listOf(2)))
        ck("tie",tally(listOf(0,2),3).leaders,listOf(0,2))
        ck("none",tally(listOf(),3).leaders,listOf<Int>())
        ck("best",bestOf(listOf(94.0,null,60.0)),listOf(true,false,false))
        ck("best1",bestOf(listOf(94.0,null)),listOf(false,false))
        ck("bestEq",bestOf(listOf(9.0,9.0)),listOf(false,false))
        ck("num",scoreNumber("94%"),94.0)
        ck("num2",scoreNumber("N/A"),null)
        ck("same",sameTitle("movie",null,"tt1","Heat","movie",5,null,"heat"),true)
        ck("diff imdb",sameTitle("movie",null,"tt1","Heat","movie",5,"tt2","Heat"),false)
        ck("type",sameTitle("tv",1,null,"x","movie",1,null,"x"),false)
        ck("lb",parseLetterboxdLine("4.2 / 5 · 1.9M ratings\nmore"),LetterboxdScore("4.2","1.9M"))
        ck("lb2",parseLetterboxdLine("Rate it"),null)
        ck("lb3",parseLetterboxdLine("4.2 / 5"),LetterboxdScore("4.2",null))
        ck("fr",parseFriendLine("Liked Rated ★★★½ by Asha on 2026-12-01"),FriendRating("Asha",3.5))
        ck("fr0",parseFriendLine("Watched by Asha"),null)
        ck("stars",stars(3.5),"★★★½")
        ck("styles",stylesFrom(listOf("new york city","satire","Whodunit"),listOf("Comedy")),listOf("Whodunnit","Satire"))
        ck("skip",stylesFrom(listOf("christmas"),listOf("Christmas")),listOf<String>())
    }

    @Test fun doorsCentreOnPeople() {
        ck("nobody", focalPoint(emptyList(), 0.2f), 0.5f)
        ck("one face", focalPoint(listOf(Interest(0.8f, 3f)), 0.2f), 0.8f)
        ck("two together beat one bigger", focalPoint(listOf(Interest(0.2f, 3f), Interest(0.75f, 2f), Interest(0.75f, 2f)), 0.2f), 0.75f)
        ck("centred", doorSlide(960f, 160f, 0.5f), -400f)
        ck("no gap on the left", doorSlide(960f, 160f, 0f), 0f)
        ck("no gap on the right", doorSlide(960f, 160f, 1f), -800f)
        ck("full screen", doorSlide(960f, 960f, 0.8f), 0f)
        ck("light skin", looksLikeSkin(0xFFE0AC90.toInt()), true)
        ck("dark skin", looksLikeSkin(0xFF6B4430.toInt()), true)
        ck("sky", looksLikeSkin(0xFF6090D0.toInt()), false)
        ck("grass", looksLikeSkin(0xFF408030.toInt()), false)
    }
}
