package logic.crypto

import neton.openssl.AeadAlgorithm
import neton.openssl.AeadKey
import neton.security.random.SecureRandom
import kotlin.io.encoding.Base64
import kotlin.io.encoding.ExperimentalEncodingApi

/**
 * 信封加密的密钥管理边界（P4-B1）。
 *
 * 用「主密钥」加/解密「每张卡的 data key」（信封外层）。业务代码不绑定任何具体
 * KMS：生产用 KMS/Vault/云厂商密钥服务实现 [KmsWalletCryptoKeyProvider]（留实现位），
 * 开发用 env 主密钥实现 [EnvWalletCryptoKeyProvider]。
 *
 * data key 的明文仅在内存短暂存在；DB 只存被包裹后的 [wrapDataKey] 结果。
 */
interface WalletCryptoKeyProvider {
    /** 用主密钥包裹（加密）一个明文 data key。返回值入库（encrypted_data_key）。 */
    suspend fun wrapDataKey(plainDataKey: ByteArray): ByteArray

    /** 用主密钥解开被包裹的 data key（仅后台打款 reveal / 解密时调用）。 */
    suspend fun unwrapDataKey(wrappedDataKey: ByteArray): ByteArray

    /** 加密方案版本，写入 encryption_version，便于密钥轮换 / 算法升级。 */
    val version: Int
}

/**
 * 开发/本地实现：主密钥来自 env `NETON_WALLET_CARD_ENC_KEY`（32 bytes base64，AES-256）。
 * 用主密钥 AES-256-GCM 包裹 data key。**仅开发环境**；生产请用 KMS provider。
 */
class EnvWalletCryptoKeyProvider(
    masterKeyBase64: String,
    override val version: Int = 1,
) : WalletCryptoKeyProvider {

    @OptIn(ExperimentalEncodingApi::class)
    private val masterKey: ByteArray = Base64.decode(masterKeyBase64).also {
        require(it.size == 32) { "NETON_WALLET_CARD_ENC_KEY must decode to 32 bytes (AES-256), got ${it.size}" }
    }

    override suspend fun wrapDataKey(plainDataKey: ByteArray): ByteArray =
        AesGcm.encrypt(masterKey, plainDataKey)

    override suspend fun unwrapDataKey(wrappedDataKey: ByteArray): ByteArray =
        AesGcm.decrypt(masterKey, wrappedDataKey)

    companion object {
        const val ENV_KEY_NAME = "NETON_WALLET_CARD_ENC_KEY"
    }
}

/**
 * AES-256-GCM backed by the same OpenSSL runtime as Neton TLS.
 * 输出 box = iv ‖ ciphertext ‖ tag（nonce 由库随机生成并内嵌，故无需单独管理 nonce）。
 */
internal object AesGcm {
    private const val NONCE_BYTES = 12
    private const val TAG_BYTES = 16
    private val emptyAad = ByteArray(0)

    /** 随机生成一个 256-bit data key（RAW 字节）。 */
    fun generateDataKey(): ByteArray = SecureRandom.bytes(AeadAlgorithm.AES_256_GCM.keySize)

    fun encrypt(key: ByteArray, plaintext: ByteArray): ByteArray {
        require(plaintext.size <= Int.MAX_VALUE - NONCE_BYTES - TAG_BYTES)
        val nonce = SecureRandom.bytes(NONCE_BYTES)
        val box = nonce.copyOf(NONCE_BYTES + plaintext.size + TAG_BYTES)
        plaintext.copyInto(box, NONCE_BYTES)
        return try {
            AeadKey(AeadAlgorithm.AES_256_GCM, key).use {
                it.seal(box, NONCE_BYTES, plaintext.size, nonce, emptyAad)
            }
            box
        } catch (failure: Throwable) {
            box.fill(0)
            throw failure
        }
    }

    fun decrypt(key: ByteArray, box: ByteArray): ByteArray {
        require(box.size >= NONCE_BYTES + TAG_BYTES) { "Invalid AES-GCM box" }
        val copy = box.copyOfRange(NONCE_BYTES, box.size)
        val nonce = box.copyOf(NONCE_BYTES)
        return try {
            AeadKey(AeadAlgorithm.AES_256_GCM, key).use {
                require(it.open(copy, 0, copy.size, nonce, emptyAad)) { "Invalid AES-GCM authentication tag" }
            }
            copy.copyOf(copy.size - TAG_BYTES)
        } finally {
            copy.fill(0)
        }
    }
}
