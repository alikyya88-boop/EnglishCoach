package com.callcoach.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.content.ComponentName;
import android.content.IntentFilter;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognitionService;
import android.speech.SpeechRecognizer;
import android.widget.TextView;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.Shadows;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowLooper;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.Collections;
import java.util.concurrent.TimeUnit;

/** Cümle tekrarında duraklamak kaydı bitirmemeli (v1.13 hatası: ilk duraklamada puan veriliyordu). */
@RunWith(RobolectricTestRunner.class)
public class SentenceRecordingTest {
    private static final String SENTENCE = "We missed the last train, so we slept at the station.";

    private ActivityController<SpeakActivity> controller;
    private SpeakActivity activity;
    private RecognitionListener mic;
    private String result;

    @Before public void startRecording() throws Exception {
        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(Manifest.permission.RECORD_AUDIO);
        ComponentName service = new ComponentName("test", "test.Recognizer");
        Shadows.shadowOf(RuntimeEnvironment.getApplication().getPackageManager()).addServiceIfNotPresent(service);
        Shadows.shadowOf(RuntimeEnvironment.getApplication().getPackageManager())
                .addIntentFilterForService(service, new IntentFilter(RecognitionService.SERVICE_INTERFACE));
        controller = Robolectric.buildActivity(SpeakActivity.class).setup();
        activity = controller.get();
        mic = (RecognitionListener) field("listener").get(activity);
        Class<?> done = Class.forName("com.callcoach.app.SpeakActivity$Done");
        InvocationHandler h = (p, m, a) -> { result = (String) a[0]; return null; };
        Method m = SpeakActivity.class.getDeclaredMethod("recordSentence", String.class, TextView.class, done, String.class);
        m.setAccessible(true);
        m.invoke(activity, SENTENCE, new TextView(activity), Proxy.newProxyInstance(done.getClassLoader(), new Class<?>[]{done}, h), null);
        assertTrue(recording());
        pass(500);
    }

    @Test public void pauseDoesNotEndTheSentence() throws Exception {
        mic.onResults(heard("we missed the last train"));
        assertNull(result);
        assertTrue(recording());
        pass(3000);
        mic.onPartialResults(heard("so we slept"));
        pass(3000);
        mic.onResults(heard("so we slept at the station"));
        assertEquals("we missed the last train so we slept at the station", result);
        assertFalse(recording());
    }

    @Test public void repeatingWordsDoesNotLowerTheScore() throws Exception {
        mic.onResults(heard("we missed the"));
        mic.onResults(heard("we missed the last train"));
        mic.onResults(heard("so we slept at the station"));
        Method m = SpeakActivity.class.getDeclaredMethod("colorMatch", TextView.class, String.class, String.class);
        m.setAccessible(true);
        assertEquals(100, m.invoke(activity, new TextView(activity), SENTENCE, result));
    }

    @Test public void fourQuietSecondsEndTheRecording() throws Exception {
        mic.onResults(heard("we missed the last train"));
        mic.onError(SpeechRecognizer.ERROR_NO_MATCH);   // arka plan gürültüsü sayacı uzatmamalı
        pass(3500);
        assertNull(result);
        pass(1000);
        assertEquals("we missed the last train", result);
    }

    @Test public void nothingHeardEndsByItself() throws Exception {
        pass(21000);
        assertEquals("", result);
    }

    @Test public void lostConnectionKeepsWhatWasHeard() throws Exception {
        mic.onPartialResults(heard("we missed the last"));
        mic.onError(SpeechRecognizer.ERROR_NETWORK);
        assertEquals("we missed the last", result);
    }

    @Test public void stopButtonEndsTheRecording() throws Exception {
        mic.onResults(heard("we missed the last train"));
        Method m = SpeakActivity.class.getDeclaredMethod("requestStop");
        m.setAccessible(true);
        m.invoke(activity);
        pass(2600);
        assertEquals("we missed the last train", result);
    }

    @Test public void leavingTheScreenCancelsQuietly() throws Exception {
        mic.onResults(heard("we missed the last train"));
        controller.pause();
        pass(30000);
        assertNull(result);
        assertFalse(recording());
    }

    private boolean recording() throws Exception { return (Boolean) field("recActive").get(activity); }

    private static void pass(long ms) { ShadowLooper.idleMainLooper(ms, TimeUnit.MILLISECONDS); }

    private static Field field(String name) throws Exception {
        Field f = SpeakActivity.class.getDeclaredField(name);
        f.setAccessible(true);
        return f;
    }

    private static Bundle heard(String text) {
        Bundle b = new Bundle();
        b.putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, new ArrayList<>(Collections.singletonList(text)));
        return b;
    }
}
