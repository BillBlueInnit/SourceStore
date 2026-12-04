package org.sourcestore.android;

import android.os.ParcelFileDescriptor;

interface IPrivilegedInstaller {
    String install(in List<ParcelFileDescriptor> apks, in long[] sizes) = 0;
    void destroy() = 16777114;
}
