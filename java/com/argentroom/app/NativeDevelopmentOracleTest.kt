// SPDX-License-Identifier: GPL-3.0-or-later
package com.argentroom.app
import com.argentroom.app.look.ParamsState
import com.argentroom.engine.CinemaDevelopment
import java.io.File
import org.junit.Assert.*
import org.junit.Assume
import org.junit.Test

class NativeDevelopmentOracleTest {
    @Test fun actualAndroidTimedAssetAndSilverFilterOracle(){
        val dest=System.getenv("ARGENTROOM_NATIVE_DEVELOPMENT_ORACLE")
        Assume.assumeTrue("native development oracle not requested",dest!=null)
        val film= CinemaDevelopment.FILM;val paper=CinemaDevelopment.PRINT
        val rows=mutableListOf<String>()
        val cases=listOf(
            Triple(film.stock,paper.stock,1),
            Triple(film.stock,"ilford_multigrade_iv_rc",1),
            Triple(film.stock,"lab_umber_fibre",1),
            Triple("kodak_tri_x_400",paper.stock,1),
            Triple("kodak_portra_400","kodak_2383",1),
            Triple(film.stock,paper.stock,2),
            Triple(film.stock,paper.stock,3))
        for((filmId,paperId,route) in cases)for(f in listOf(0)+film.seconds)for(p in listOf(0)+paper.seconds){
            val state=ParamsState().apply{
                filmProfile=filmId;printProfile=paperId;filmDevelopmentSeconds=f;printDevelopmentSeconds=p
                scanFilm=route==2;digitalIntermediate=route==3
                paperGrade="2"
            }
            val params=state.toParams()
            assertEquals(film.stored(f),params.filmDevelopmentSeconds)
            assertEquals(paper.stored(p),params.printDevelopmentSeconds)
            val ef=film.asset(params.filmProfile,params.filmDevelopmentSeconds)
            val ep=paper.asset(params.printProfile,params.printDevelopmentSeconds)
            val e=params.enlarger
            rows+=(listOf(filmId,paperId,route,f,p,params.filmDevelopmentSeconds,params.printDevelopmentSeconds,ef,ep,
                e.printExposure,e.yFilterNeutral,e.mFilterNeutral,e.cFilterNeutral,
                if(params.settings.neutralPrintFiltersFromDatabase)1 else 0).joinToString("\t"))
        }
        assertEquals(252,rows.size)
        File(checkNotNull(dest)).writeText(rows.joinToString("\n",postfix="\n"))
    }
}
