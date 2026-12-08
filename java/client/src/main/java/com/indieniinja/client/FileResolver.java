package com.indieniinja.client;

import com.badlogic.gdx.files.FileHandle;

@FunctionalInterface
interface FileResolver {
    FileHandle resolve(String relativePath);
}
