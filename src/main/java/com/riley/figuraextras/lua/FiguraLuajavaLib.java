package com.riley.figuraextras.lua;

import org.luaj.vm2.lib.jse.LuajavaLib;

public class FiguraLuajavaLib extends LuajavaLib {

    @Override
    protected Class<?> classForName(String name) throws ClassNotFoundException {

        if (!isAllowed(name)) {
            throw new ClassNotFoundException("FiguraExtras blocked Java class: " + name);
        }

        return Class.forName(name, true, Thread.currentThread().getContextClassLoader());
    }

    private boolean isAllowed(String name) {
        return name.equals("com.riley.figuraextras.video.VideoPlayer")
            || name.equals("com.riley.figuraextras.video.VideoLoader")
            || name.equals("com.riley.figuraextras.video.AudioExtractor");
    }
}