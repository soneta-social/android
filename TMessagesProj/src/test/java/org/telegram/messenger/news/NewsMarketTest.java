package org.telegram.messenger.news;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;
import org.telegram.messenger.NewsMarket;

import java.util.ArrayList;
import java.util.Arrays;

public class NewsMarketTest {

    @Test
    public void cashtagTickers() {
        assertEquals("TON", NewsMarket.cashtagTicker("$TON"));
        assertEquals("BTC", NewsMarket.cashtagTicker(" $btc "));
        assertNull(NewsMarket.cashtagTicker("$1INCH"));
        assertNull(NewsMarket.cashtagTicker("$A"));
        assertNull(NewsMarket.cashtagTicker("$ABCDEFGHIJK"));
        assertNull(NewsMarket.cashtagTicker("$TON news"));
        assertNull(NewsMarket.cashtagTicker("TON"));
        assertNull(NewsMarket.cashtagTicker("#TON"));
        assertNull(NewsMarket.cashtagTicker("$ТОН"));
    }

    @Test
    public void quoteCurrenciesHaveNoMarket() {
        assertEquals("TONUSDT", NewsMarket.symbol("TON"));
        assertNull(NewsMarket.symbol("USDT"));
        assertNull(NewsMarket.symbol("USD"));
    }

    @Test
    public void bybitCandlesAreOldestFirst() {
        String json = "{\"retCode\":0,\"retMsg\":\"OK\",\"result\":{\"symbol\":\"TONUSDT\",\"category\":\"spot\",\"list\":["
            + "[\"1765700000000\",\"1.20\",\"1.25\",\"1.18\",\"1.22\",\"100\",\"120\"],"
            + "[\"1765698200000\",\"1.10\",\"1.21\",\"1.09\",\"1.20\",\"100\",\"120\"]]}}";
        assertEquals(Arrays.asList(
            new NewsMarket.Candle(1765698200, 1.10, 1.21, 1.09, 1.20),
            new NewsMarket.Candle(1765700000, 1.20, 1.25, 1.18, 1.22)
        ), NewsMarket.parseBybitCandles(json));
    }

    @Test
    public void bybitErrorsAndEmptyAnswersHaveNoCandles() {
        assertNull(NewsMarket.parseBybitCandles("{\"retCode\":10001,\"retMsg\":\"Not supported symbols\",\"result\":{}}"));
        assertNull(NewsMarket.parseBybitCandles("{\"retCode\":0,\"result\":{\"list\":[]}}"));
        assertNull(NewsMarket.parseBybitCandles("not json"));
    }

    @Test
    public void binanceCandles() {
        String json = "[[1765698200000,\"1.10\",\"1.21\",\"1.09\",\"1.20\",\"5\",1765700000000,\"6\",1,\"1\",\"1\",\"0\"]]";
        assertEquals(Arrays.asList(new NewsMarket.Candle(1765698200, 1.10, 1.21, 1.09, 1.20)), NewsMarket.parseBinanceCandles(json));
        assertNull(NewsMarket.parseBinanceCandles("{\"code\":-1121,\"msg\":\"Invalid symbol.\"}"));
    }

    @Test
    public void changeIsFromTheFirstOpen() {
        ArrayList<NewsMarket.Candle> candles = new ArrayList<>(Arrays.asList(
            new NewsMarket.Candle(0, 2.0, 2.0, 2.0, 2.0),
            new NewsMarket.Candle(1, 2.0, 3.0, 2.0, 2.5)));
        NewsMarket.Change change = NewsMarket.change(candles, 2.5);
        assertEquals(0.5, change.delta, 0);
        assertEquals(25.0, change.percent, 0);
        assertNull(NewsMarket.change(new ArrayList<>(), 1.0));
    }

    @Test
    public void priceText() {
        assertEquals("$97,412.50", NewsMarket.priceText(97412.5));
        assertEquals("$1.1153", NewsMarket.priceText(1.11534));
        assertEquals("$0.00001234", NewsMarket.priceText(0.00001234));
        assertEquals("−$0.0750 (−6.32%)", NewsMarket.changeText(new NewsMarket.Change(-0.075, -6.32), 1.112));
        assertEquals("+$3.20 (+0.41%)", NewsMarket.changeText(new NewsMarket.Change(3.2, 0.41), 780.0));
    }
}
