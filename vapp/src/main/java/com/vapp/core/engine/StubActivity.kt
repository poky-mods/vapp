package com.vapp.core.engine

import android.app.Activity
import android.os.Bundle

/**
 * Base class for the stub activities declared in the library manifest.
 *
 * A guest activity cannot be launched directly: the system only starts
 * components that belong to the host APK. [Engine] resolves the guest activity,
 * reserved one stub slot, and the stub is what the system actually starts; it
 * then hands control to the guest's real activity class.
 */
abstract class StubActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Engine.onStubActivityCreate(this, savedInstanceState)
    }

    override fun onResume() {
        super.onResume()
        Engine.onStubActivityResume(this)
    }

    override fun onDestroy() {
        Engine.onStubActivityDestroy(this)
        super.onDestroy()
    }
}

// One class per guest process slot (:p0 … :p7). The count is asserted by
// tools/check_project.py against the manifest so the pool cannot silently drift.
class StubActivity0 : StubActivity()
class StubActivity1 : StubActivity()
class StubActivity2 : StubActivity()
class StubActivity3 : StubActivity()
class StubActivity4 : StubActivity()
class StubActivity5 : StubActivity()
class StubActivity6 : StubActivity()
class StubActivity7 : StubActivity()
