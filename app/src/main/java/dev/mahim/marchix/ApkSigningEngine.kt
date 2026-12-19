package dev.mahim.marchix

import android.content.ContentResolver
import android.net.Uri
import com.android.apksig.ApkSigner
import com.android.apksig.ApkVerifier
import org.bouncycastle.asn1.ASN1Primitive
import org.bouncycastle.asn1.pkcs.PrivateKeyInfo
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.X509CertificateHolder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.openssl.PEMParser
import org.bouncycastle.openssl.jcajce.JcaPEMKeyConverter
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.bouncycastle.jce.provider.BouncyCastleProvider
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.math.BigInteger
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.MessageDigest
import java.util.Date

/** Local APK signing and verification. All work is intended for a worker thread. */
class ApkSigningEngine(private val resolver: ContentResolver, private val workDir: File) {
    data class KeyMaterial(val privateKey: PrivateKey, val certificate: X509Certificate)
    data class Verification(
        val verified: Boolean,
        val v1: Boolean,
        val v2: Boolean,
        val v3: Boolean,
        val v4: Boolean,
        val certificateSha256: List<String>,
        val warnings: List<String>
    )

    fun copyToWork(uri: Uri, suffix: String = ".apk"): File {
        val target = File.createTempFile("marchix_apk_", suffix, workDir)
        resolver.openInputStream(uri)?.use { input -> FileOutputStream(target).use { input.copyTo(it) } }
            ?: throw IllegalArgumentException("Cannot read selected APK")
        return target
    }

    fun sign(input: File, output: File, key: KeyMaterial, idsig: File = File(output.absolutePath + ".idsig")) {
        require(input.isFile && input.length() > 0) { "Input APK is empty or missing" }
        require(input.canonicalFile != output.canonicalFile) { "Choose a different output file" }
        val config = ApkSigner.SignerConfig.Builder("MArchix", key.privateKey, listOf(key.certificate)).build()
        ApkSigner.Builder(listOf(config))
            .setInputApk(input)
            .setOutputApk(output)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .setV4SigningEnabled(true)
            .setV4SignatureOutputFile(idsig)
            .setAlignmentPreserved(false)
            .setLibraryPageAlignmentBytes(16 * 1024)
            .setCreatedBy("MArchix APK Toolkit")
            .build()
            .sign()
    }

    fun verify(apk: File): Verification {
        val verifier = ApkVerifier.Builder(apk)\n        val idsig = File(apk.absolutePath + ".idsig")\n        if (idsig.isFile) verifier.setV4SignatureFile(idsig)\n        val result = verifier.build().verify()
        val certs = result.signerCertificates.map { cert ->
            MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02X".format(it) }
        }
        return Verification(
            result.isVerified,
            result.isVerifiedUsingV1Scheme,
            result.isVerifiedUsingV2Scheme,
            result.isVerifiedUsingV3Scheme,
            result.isVerifiedUsingV4Scheme,
            certs,
            result.errors.map { it.toString() } + result.warnings.map { it.toString() }
        )
    }

    fun loadKeyStore(file: File, storePassword: CharArray, alias: String, keyPassword: CharArray): KeyMaterial {
        val type = when (file.extension.lowercase()) {
            "bks" -> "BKS"
            else -> "JKS"
        }
        val provider = if (type == "BKS") BouncyCastleProvider() else null
        val store = if (provider == null) KeyStore.getInstance(type) else KeyStore.getInstance(type, provider)
        FileInputStream(file).use { store.load(it, storePassword) }
        val key = store.getKey(alias, keyPassword) as? PrivateKey
            ?: throw IllegalArgumentException("No private key found for alias '$alias'")
        val cert = store.getCertificate(alias) as? X509Certificate
            ?: throw IllegalArgumentException("No X.509 certificate found for alias '$alias'")
        return KeyMaterial(key, cert)
    }

    fun loadPk8AndCertificate(pk8: File, pem: File): KeyMaterial {
        val provider = BouncyCastleProvider()
        val privateKey = if (pk8.extension.lowercase() == "pem") {
            PEMParser(pk8.reader()).use { parser ->
                val obj = parser.readObject()
                JcaPEMKeyConverter().setProvider(provider).getPrivateKey(obj as PrivateKeyInfo)
            }
        } else {
            val info = PrivateKeyInfo.getInstance(ASN1Primitive.fromByteArray(pk8.readBytes()))
            JcaPEMKeyConverter().setProvider(provider).getPrivateKey(info)
        }
        val cert = PEMParser(pem.reader()).use { parser ->
            val holder = parser.readObject() as? X509CertificateHolder
                ?: throw IllegalArgumentException("Certificate PEM must contain an X.509 certificate")
            JcaX509CertificateConverter().setProvider(provider).getCertificate(holder)
        }
        return KeyMaterial(privateKey, cert)
    }

    companion object {
        fun createKeyPair(): KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()

        fun createCertificate(
            pair: KeyPair,
            commonName: String,
            organization: String,
            validityYears: Int
        ): X509Certificate {
            require(validityYears in 1..100) { "Validity must be 1–100 years" }
            val provider = BouncyCastleProvider()
            val subject = X500Name("CN=${escapeDn(commonName)}, O=${escapeDn(organization)}, C=BD")
            val now = System.currentTimeMillis()
            val builder = JcaX509v3CertificateBuilder(
                subject, BigInteger(159, SecureRandom()).abs().add(BigInteger.ONE),
                Date(now - 60_000), Date(now + validityYears.toLong() * 365L * 24L * 60L * 60L * 1000L),
                subject, pair.public
            )
            val signer = JcaContentSignerBuilder("SHA256withRSA").setProvider(provider).build(pair.private)
            return JcaX509CertificateConverter().setProvider(provider).getCertificate(builder.build(signer))
        }

        private fun escapeDn(value: String) = value.replace("\\", "\\\\").replace(",", "\\,").replace("+", "\\+")
    }
}

/** Generates JKS files in app-private storage. Export the result with SAF if desired. */
object ApkKeystoreGenerator {
    fun generate(
        output: File,
        alias: String,
        storePassword: CharArray,
        keyPassword: CharArray,
        commonName: String,
        organization: String,
        validityYears: Int
    ) {
        require(alias.isNotBlank()) { "Alias is required" }
        require(storePassword.size >= 6 && keyPassword.size >= 6) { "Passwords must contain at least 6 characters" }
        val pair = ApkSigningEngine.createKeyPair()
        val certificate = ApkSigningEngine.createCertificate(pair, commonName, organization, validityYears)
        val store = KeyStore.getInstance("JKS")
        store.load(null, storePassword)
        store.setKeyEntry(alias, pair.private, keyPassword, arrayOf(certificate))
        output.parentFile?.mkdirs()
        FileOutputStream(output).use { store.store(it, storePassword) }
    }
}
