package com.riley.figuraextras.lua;

import org.luaj.vm2.lib.jse.LuajavaLib;

public class FiguraLuajavaLib extends LuajavaLib {

    @Override
    protected Class<?> classForName(String name) throws ClassNotFoundException {
        return Class.forName(
            name,
            true,
            Thread.currentThread().getContextClassLoader()
        );
    }
}