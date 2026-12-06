package kr.ac.cbnu.campusshade

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime

class WeatherDetailTest {
    @Test fun observedClockIsTwelveHour() {
        assertEquals("오후 9:00 기준", WeatherDetail.observedClock(LocalDateTime.of(2026, 12, 3, 21, 0)))
        assertEquals("오전 7:05 기준", WeatherDetail.observedClock(LocalDateTime.of(2026, 12, 3, 7, 5)))
        assertEquals("오후 12:00 기준", WeatherDetail.observedClock(LocalDateTime.of(2026, 12, 3, 12, 0)))
        assertEquals("오전 12:30 기준", WeatherDetail.observedClock(LocalDateTime.of(2026, 12, 3, 0, 30)))
    }

    @Test fun numbers() {
        assertEquals("7.9°", WeatherDetail.temperature(7.9))
        assertEquals("-3.0°", WeatherDetail.temperature(-3.04))
        assertEquals("--°", WeatherDetail.temperature(Double.NaN))
        assertEquals("65 %", WeatherDetail.humidity(65.0))
        assertEquals("-- %", WeatherDetail.humidity(Double.NaN))
        assertEquals("0.7 m/s", WeatherDetail.wind(0.7))
        assertEquals("-- m/s", WeatherDetail.wind(Double.NaN))
        assertEquals("0 /10", WeatherDetail.cloud(0.0))
        assertEquals("7 /10", WeatherDetail.cloud(0.66))
        assertEquals("-- /10", WeatherDetail.cloud(Double.NaN))
    }

    @Test fun humidityBarStaysInRange() {
        assertEquals(65, WeatherDetail.humidityBar(65.4))
        assertEquals(100, WeatherDetail.humidityBar(103.0))
        assertEquals(0, WeatherDetail.humidityBar(-1.0))
        assertEquals(0, WeatherDetail.humidityBar(Double.NaN))
    }

    @Test fun windGradesFollowTheBeaufortSteps() {
        assertEquals("약함", WeatherDetail.windGrade(0.0))
        assertEquals("약함", WeatherDetail.windGrade(0.7))
        assertEquals("약함", WeatherDetail.windGrade(1.5))
        assertEquals("약함", WeatherDetail.windGrade(1.54)) // shown as 1.5
        assertEquals("보통", WeatherDetail.windGrade(1.6))
        assertEquals("보통", WeatherDetail.windGrade(3.3))
        assertEquals("약간 강함", WeatherDetail.windGrade(3.4))
        assertEquals("약간 강함", WeatherDetail.windGrade(7.9))
        assertEquals("강함", WeatherDetail.windGrade(8.0))
        assertEquals("강함", WeatherDetail.windGrade(13.8))
        assertEquals("매우 강함", WeatherDetail.windGrade(13.9))
        assertNull(WeatherDetail.windGrade(Double.NaN))
    }

    @Test fun cloudDotsAreTenths() {
        assertEquals(0, WeatherDetail.cloudDots(0.0))
        assertEquals(3, WeatherDetail.cloudDots(0.3))
        assertEquals(10, WeatherDetail.cloudDots(1.0))
        assertEquals(10, WeatherDetail.cloudDots(1.2))
        assertEquals(0, WeatherDetail.cloudDots(Double.NaN))
    }

    @Test fun skyLine() {
        assertEquals("맑음 · 구름 없음", WeatherDetail.skyLine(0.0))
        assertEquals("맑음 · 구름 조금", WeatherDetail.skyLine(0.3))
        assertEquals("구름많음", WeatherDetail.skyLine(0.7))
        assertEquals("흐림", WeatherDetail.skyLine(1.0))
        assertNull(WeatherDetail.skyLine(Double.NaN))
    }

    @Test fun source() {
        val at = LocalDateTime.of(2026, 12, 3, 21, 0)
        assertEquals("청주 ASOS (131) · 12/03 21:00 관측", WeatherDetail.source("청주 ASOS (131)", at))
        assertEquals("12/03 21:00 관측", WeatherDetail.source(" ", at))
        assertEquals("청주 ASOS (131)", WeatherDetail.source("청주 ASOS (131)", null))
        assertNull(WeatherDetail.source(null, null))
    }
}
