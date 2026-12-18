package io.github.reosam.rex.data

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.convert
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.value
import platform.CoreFoundation.CFDictionaryAddValue
import platform.CoreFoundation.CFDictionaryCreateMutable
import platform.CoreFoundation.CFMutableDictionaryRef
import platform.CoreFoundation.CFRelease
import platform.CoreFoundation.CFTypeRef
import platform.CoreFoundation.CFTypeRefVar
import platform.CoreFoundation.kCFBooleanTrue
import platform.CoreFoundation.kCFTypeDictionaryKeyCallBacks
import platform.CoreFoundation.kCFTypeDictionaryValueCallBacks
import platform.Foundation.CFBridgingRelease
import platform.Foundation.CFBridgingRetain
import platform.Foundation.NSData
import platform.Foundation.NSString
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.create
import platform.Foundation.dataUsingEncoding
import platform.Security.SecItemAdd
import platform.Security.SecItemCopyMatching
import platform.Security.SecItemDelete
import platform.Security.errSecItemNotFound
import platform.Security.errSecSuccess
import platform.Security.kSecAttrAccessible
import platform.Security.kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
import platform.Security.kSecAttrAccount
import platform.Security.kSecAttrService
import platform.Security.kSecClass
import platform.Security.kSecClassGenericPassword
import platform.Security.kSecMatchLimit
import platform.Security.kSecMatchLimitOne
import platform.Security.kSecReturnData
import platform.Security.kSecValueData
import platform.darwin.OSStatus

/** A Keychain call that didn't succeed, with the system's status code. */
class KeychainException(val status: Int) : Exception("Keychain status $status")

/**
 * iPhone: the API key in the Keychain, as a generic password readable after the phone's first unlock
 * (so a refresh in the background can use it), kept on this device only and never in a backup.
 *
 * The service name is fixed rather than taken from the bundle id, which SideStore changes when it
 * re-signs the app. Without an access group entitlement the item belongs to the app alone.
 */
@OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)
class KeychainSecretStore(
    private val service: String = "io.github.reosam.rex",
    private val account: String = "api-key",
) : SecretStore {

    override fun readApiKey(): String? = memScoped {
        val query = query(
            kSecReturnData to kCFBooleanTrue,
            kSecMatchLimit to kSecMatchLimitOne,
        )
        val result = alloc<CFTypeRefVar>()
        val status = SecItemCopyMatching(query, result.ptr)
        CFRelease(query)
        when (status) {
            errSecSuccess -> {
                val data = CFBridgingRelease(result.value) as? NSData ?: return null
                NSString.create(data = data, encoding = NSUTF8StringEncoding)?.toString()
                    ?.trim()?.takeIf { it.isNotEmpty() }
            }
            errSecItemNotFound -> null
            else -> throw KeychainException(status)
        }
    }

    override fun writeApiKey(key: String) {
        delete()
        @Suppress("CAST_NEVER_SUCCEEDS")
        val data = (key as NSString).dataUsingEncoding(NSUTF8StringEncoding)
            ?: throw KeychainException(errSecParamError)
        val value = CFBridgingRetain(data)
        val query = query(
            kSecValueData to value,
            kSecAttrAccessible to kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly,
        )
        val status = SecItemAdd(query, null)
        CFRelease(query)
        CFRelease(value)
        if (status != errSecSuccess) throw KeychainException(status)
    }

    override fun clear() {
        delete()
    }

    private fun delete() {
        val query = query()
        val status = SecItemDelete(query)
        CFRelease(query)
        if (status != errSecSuccess && status != errSecItemNotFound) throw KeychainException(status)
    }

    /** The item's class, service and account, and [extra]; the caller releases it. */
    private fun query(vararg extra: Pair<CFTypeRef?, CFTypeRef?>): CFMutableDictionaryRef? {
        val dict = CFDictionaryCreateMutable(
            null, (3 + extra.size).convert(), kCFTypeDictionaryKeyCallBacks.ptr, kCFTypeDictionaryValueCallBacks.ptr,
        )
        val serviceRef = CFBridgingRetain(service)
        val accountRef = CFBridgingRetain(account)
        CFDictionaryAddValue(dict, kSecClass, kSecClassGenericPassword)
        CFDictionaryAddValue(dict, kSecAttrService, serviceRef)
        CFDictionaryAddValue(dict, kSecAttrAccount, accountRef)
        for ((k, v) in extra) CFDictionaryAddValue(dict, k, v)
        // The dictionary holds its own references now
        CFRelease(serviceRef)
        CFRelease(accountRef)
        return dict
    }

    private companion object {
        /** errSecParam: one or more parameters passed to a function were not valid. */
        const val errSecParamError: OSStatus = -50
    }
}
