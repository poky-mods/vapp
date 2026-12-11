package com.vapp.core.engine

/*
 * Superseded: the stub pool now lives in StubActivities.kt.
 *
 * The previous pool here (`StubActivity0` … `StubActivity7`) had one class per
 * process slot and could not express a guest activity's launch mode or
 * orientation, because those are properties of a manifest declaration rather
 * than of a runtime call.
 *
 * The pool was therefore rebuilt as `BaseStubActivity` plus one concrete class
 * per slot *per variant* (`StubActivityP0`, `StubActivityP0SingleTop`,
 * `StubActivityP0SingleTask`, `StubActivityP0Portrait`, `StubActivityP0Landscape`,
 * and the same five for `P1` … `P3`). The mapping from a guest activity to a
 * variant is `LaunchPolicy.variantFor`, which is unit-tested on the JVM.
 *
 * This file is kept only because it could not be removed in this change; it
 * declares nothing and nothing references it.
 */
