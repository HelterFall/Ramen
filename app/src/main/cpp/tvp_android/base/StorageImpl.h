// SPDX-License-Identifier: BSD-3-Clause
// Android platform hooks for the shared KiriKiriZ StorageIntf.

#ifndef RAMEN_TVP_ANDROID_STORAGE_IMPL_H
#define RAMEN_TVP_ANDROID_STORAGE_IMPL_H

#include <jni.h>

#include "StorageIntf.h"

void TVPAndroidSetJavaVm(JavaVM *vm);
void TVPAndroidMountXp3Provider(JNIEnv *env, jobject provider, const ttstr &archiveName);
void TVPAndroidUnmountXp3Provider();
void TVPAndroidMountGameDirectory(const ttstr &absolutePath);
void TVPAndroidUnmountGameDirectory();
void TVPAndroidClearArchiveCache();
void TVPAndroidClearUpstreamArchiveCache();

tTVPArchive *TVPOpenArchive(const ttstr &name);
ttstr TVPGetTemporaryName();
ttstr TVPGetAppPath();
void TVPPreNormalizeStorageName(ttstr &name);
iTVPStorageMedia *TVPCreateFileMedia();
bool TVPRemoveFile(const ttstr &name);
bool TVPRemoveFolder(const ttstr &name);
bool TVPCreateFolders(const ttstr &folder);

#endif
