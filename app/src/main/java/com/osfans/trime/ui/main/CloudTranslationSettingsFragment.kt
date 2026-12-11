/*
 * SPDX-FileCopyrightText: 2026 KeyWords IME contributors
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package com.osfans.trime.ui.main

import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import com.osfans.trime.R
import com.osfans.trime.data.prefs.AppPrefs
import com.osfans.trime.data.translation.CLOUD_CANDIDATE_DELAY_MAX_MS
import com.osfans.trime.data.translation.CLOUD_CANDIDATE_DELAY_STEP_MS
import com.osfans.trime.data.translation.CandidateTranslationSourceMode
import com.osfans.trime.data.translation.CloudProviderForm
import com.osfans.trime.data.translation.CloudTranslationConfigStore
import com.osfans.trime.data.translation.CloudTranslationProviderType
import com.osfans.trime.databinding.FragmentCloudTranslationSettingsBinding
import com.osfans.trime.ime.candidates.bilingual.BILINGUAL_TRANSLATION_DELAY_STEP_MS
import com.osfans.trime.ime.candidates.bilingual.BilingualCandidateSource
import com.osfans.trime.ime.candidates.compact.CompactTranslationMode

/**
 * 「翻译与发音」页：候选词来源（本地／云端／混合）＋ 云翻译服务商与自建密钥。
 *
 * 分段点选只切换正在编辑的服务商，保存才写进配置；密钥走 AndroidKeyStore 加密单存，
 * 不落 SharedPreferences，也不进日志。
 */
class CloudTranslationSettingsFragment : Fragment(R.layout.fragment_cloud_translation_settings) {
    private enum class Field {
        ENDPOINT,
        IDENTIFIER,
        SECRET,
        MODEL,
    }

    private data class ProviderFields(
        val visible: Set<Field>,
        val required: Set<Field>,
    )

    private val prefs = AppPrefs.defaultInstance()
    private val config = CloudTranslationConfigStore()
    private var viewBinding: FragmentCloudTranslationSettingsBinding? = null
    private val binding: FragmentCloudTranslationSettingsBinding
        get() = requireNotNull(viewBinding)

    private var editing = CloudTranslationProviderType.BAIDU_FANYI
    private var updatingTranslationUi = false
    private var secretHintRes: CharSequence? = null

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        viewBinding = FragmentCloudTranslationSettingsBinding.bind(view)
        binding.candidateSourceLocal.setOnClickListener {
            applyCandidateSource(CandidateTranslationSourceMode.LOCAL_ONLY)
        }
        binding.candidateSourceCloud.setOnClickListener {
            ensureConsent { applyCandidateSource(CandidateTranslationSourceMode.CLOUD_ONLY) }
        }
        binding.candidateSourceHybrid.setOnClickListener {
            ensureConsent { applyCandidateSource(CandidateTranslationSourceMode.LOCAL_THEN_CLOUD) }
        }
        binding.providerBaidu.setOnClickListener { selectProvider(CloudTranslationProviderType.BAIDU_FANYI) }
        binding.providerOpenai.setOnClickListener { selectProvider(CloudTranslationProviderType.OPENAI_COMPATIBLE) }
        binding.providerCustom.setOnClickListener { selectProvider(CloudTranslationProviderType.CUSTOM) }
        binding.providerAliyun.setOnClickListener { selectProvider(CloudTranslationProviderType.ALIYUN) }
        binding.providerSave.setOnClickListener { saveProvider() }
        binding.providerClear.setOnClickListener { clearProvider() }
        setupTranslationSettings()
        renderCandidateSource(prefs.cloudTranslation.candidateSource.getValue())
        // 内置云没有可填的凭证，落在自建第一家，免得进来是一片空白。
        editing = config.activeProvider().takeUnless { it == CloudTranslationProviderType.KEYWORDS }
            ?: CloudTranslationProviderType.BAIDU_FANYI
        renderProvider()
    }

    override fun onDestroyView() {
        viewBinding = null
        super.onDestroyView()
    }

    private fun ensureConsent(action: () -> Unit) {
        if (prefs.cloudTranslation.consentGranted.getValue()) {
            action()
            return
        }
        AlertDialog.Builder(requireContext())
            .setTitle(R.string.cloud_translation_consent_title)
            .setMessage(R.string.cloud_translation_consent_message)
            .setPositiveButton(R.string.cloud_translation_consent_confirm) { _, _ ->
                prefs.cloudTranslation.consentGranted.setValue(true)
                action()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun applyCandidateSource(mode: CandidateTranslationSourceMode) {
        prefs.cloudTranslation.candidateSource.setValue(mode)
        renderCandidateSource(mode)
    }

    private fun renderCandidateSource(mode: CandidateTranslationSourceMode) {
        if (viewBinding == null) return
        binding.candidateSourceLocal.isSelected = mode == CandidateTranslationSourceMode.LOCAL_ONLY
        binding.candidateSourceCloud.isSelected = mode == CandidateTranslationSourceMode.CLOUD_ONLY
        binding.candidateSourceHybrid.isSelected = mode == CandidateTranslationSourceMode.LOCAL_THEN_CLOUD
    }

    /** 候选译词显示（2026-10-07 从「输入设置」迁入）：偏好键不变，只搬界面。 */
    private fun setupTranslationSettings() {
        binding.translationSwitch.setOnCheckedChangeListener { _, checked ->
            if (!updatingTranslationUi) prefs.candidates.bilingualTranslation.setValue(checked)
            renderTranslationSettings()
        }
        binding.bilingualSourceEn.setOnClickListener {
            prefs.candidates.bilingualSource.setValue(BilingualCandidateSource.QINGJIAN_EN)
            renderTranslationSettings()
        }
        binding.bilingualSourceCedict.setOnClickListener {
            prefs.candidates.bilingualSource.setValue(BilingualCandidateSource.CC_CEDICT)
            renderTranslationSettings()
        }
        binding.translationModeWord.setOnClickListener {
            prefs.candidates.compactTranslationMode.setValue(CompactTranslationMode.WORD)
            renderTranslationSettings()
        }
        binding.translationModeAdaptive.setOnClickListener {
            prefs.candidates.compactTranslationMode.setValue(CompactTranslationMode.ADAPTIVE)
            renderTranslationSettings()
        }
        binding.translationModeSentence.setOnClickListener {
            prefs.candidates.compactTranslationMode.setValue(CompactTranslationMode.SENTENCE_FIRST)
            renderTranslationSettings()
        }
        binding.translationDelaySlider.max = CLOUD_CANDIDATE_DELAY_MAX_MS / BILINGUAL_TRANSLATION_DELAY_STEP_MS
        binding.translationDelaySlider.setOnSeekBarChangeListener(
            sliderListener { progress ->
                prefs.candidates.bilingualTranslationDelay.setValue(progress * BILINGUAL_TRANSLATION_DELAY_STEP_MS)
            },
        )
        binding.cloudTranslationDelaySlider.max = CLOUD_CANDIDATE_DELAY_MAX_MS / CLOUD_CANDIDATE_DELAY_STEP_MS
        binding.cloudTranslationDelaySlider.setOnSeekBarChangeListener(
            sliderListener { progress ->
                prefs.candidates.cloudTranslationDelay.setValue(progress * CLOUD_CANDIDATE_DELAY_STEP_MS)
            },
        )
        renderTranslationSettings()
    }

    private fun sliderListener(write: (Int) -> Unit) = object : android.widget.SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: android.widget.SeekBar?, progress: Int, fromUser: Boolean) {
            if (fromUser && !updatingTranslationUi) write(progress)
        }

        override fun onStartTrackingTouch(seekBar: android.widget.SeekBar?) = Unit

        override fun onStopTrackingTouch(seekBar: android.widget.SeekBar?) = Unit
    }

    private fun renderTranslationSettings() {
        if (viewBinding == null) return
        val candidates = prefs.candidates
        val translationEnabled = candidates.bilingualTranslation.getValue()
        updatingTranslationUi = true
        binding.translationSwitch.isChecked = translationEnabled
        binding.bilingualSourceEn.isSelected = candidates.bilingualSource.getValue() == BilingualCandidateSource.QINGJIAN_EN
        binding.bilingualSourceCedict.isSelected = candidates.bilingualSource.getValue() == BilingualCandidateSource.CC_CEDICT
        val mode = candidates.compactTranslationMode.getValue()
        binding.translationModeWord.isSelected = mode == CompactTranslationMode.WORD
        binding.translationModeAdaptive.isSelected = mode == CompactTranslationMode.ADAPTIVE
        binding.translationModeSentence.isSelected = mode == CompactTranslationMode.SENTENCE_FIRST
        val delayMs = candidates.bilingualTranslationDelay.getValue()
        binding.translationDelaySlider.progress = delayMs / BILINGUAL_TRANSLATION_DELAY_STEP_MS
        binding.translationDelayValue.text = getString(R.string.quick_settings_delay_value, delayMs)
        val cloudDelayMs = candidates.cloudTranslationDelay.getValue().coerceIn(0, CLOUD_CANDIDATE_DELAY_MAX_MS)
        binding.cloudTranslationDelaySlider.progress = cloudDelayMs / CLOUD_CANDIDATE_DELAY_STEP_MS
        binding.cloudTranslationDelayValue.text = getString(R.string.quick_settings_delay_value, cloudDelayMs)
        binding.translationOptions.alpha = if (translationEnabled) 1f else 0.4f
        for (row in listOf(
            binding.bilingualSourceEn,
            binding.bilingualSourceCedict,
            binding.translationModeWord,
            binding.translationModeAdaptive,
            binding.translationModeSentence,
            binding.translationDelaySlider,
            binding.cloudTranslationDelaySlider,
        )) {
            row.isEnabled = translationEnabled
        }
        updatingTranslationUi = false
    }

    private fun selectProvider(type: CloudTranslationProviderType) {
        editing = type
        renderProvider()
    }

    private fun saveProvider() {
        // 加密凭证依赖 AndroidKeyStore，Android 6.0 以下存不进去，也不能让它抛异常。
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            binding.providerStatus.setText(R.string.cloud_translation_unsupported_device)
            return
        }
        val form = currentForm()
        // 密钥格不回显已存密钥：留空 = 沿用旧密钥，不算缺项。
        val missing = fieldsOf(editing).required.filter {
            valueIn(form, it).isBlank() && !(it == Field.SECRET && config.hasSecret(editing))
        }
        if (missing.isNotEmpty()) {
            Toast.makeText(requireContext(), R.string.cloud_translation_provider_incomplete, Toast.LENGTH_SHORT)
                .show()
            return
        }
        config.save(editing, form)
        // 填密钥的目的就是补本地词典的长尾，顺手把来源切到混合，省一次点击。
        ensureConsent {
            if (prefs.cloudTranslation.candidateSource.getValue() == CandidateTranslationSourceMode.LOCAL_ONLY) {
                applyCandidateSource(CandidateTranslationSourceMode.LOCAL_THEN_CLOUD)
            }
        }
        renderProvider()
    }

    private fun clearProvider() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        config.clear(editing)
        renderProvider()
    }

    private fun currentForm() = CloudProviderForm(
        endpoint = textOf(binding.credentialEndpointInput.text?.toString()),
        identifier = textOf(binding.credentialIdentifierInput.text?.toString()),
        secret = textOf(binding.credentialSecretInput.text?.toString()),
        model = textOf(binding.credentialModelInput.text?.toString()),
    )

    private fun textOf(value: String?): String = value.orEmpty().trim()

    private fun renderProvider() {
        val form = config.form(editing)
        val fields = fieldsOf(editing)
        binding.credentialEndpointInput.setText(form.endpoint)
        binding.credentialIdentifierInput.setText(form.identifier)
        // 安全项：已存密钥不回显明文，占位提示「留空沿用」。store 里仍有真值，保存时留空即可。
        binding.credentialSecretInput.setText("")
        if (secretHintRes == null) secretHintRes = binding.credentialSecretInput.hint
        binding.credentialSecretInput.hint =
            if (config.hasSecret(editing)) getString(R.string.cloud_translation_secret_saved_hint) else secretHintRes
        binding.credentialModelInput.setText(form.model)
        binding.providerGuide.setText(guideRes(editing))
        binding.credentialEndpoint.visibility = visibilityOf(fields, Field.ENDPOINT)
        binding.credentialIdentifier.visibility = visibilityOf(fields, Field.IDENTIFIER)
        binding.credentialSecret.visibility = visibilityOf(fields, Field.SECRET)
        binding.credentialModel.visibility = visibilityOf(fields, Field.MODEL)
        binding.providerBaidu.isSelected = editing == CloudTranslationProviderType.BAIDU_FANYI
        binding.providerOpenai.isSelected = editing == CloudTranslationProviderType.OPENAI_COMPATIBLE
        binding.providerCustom.isSelected = editing == CloudTranslationProviderType.CUSTOM
        binding.providerAliyun.isSelected = editing == CloudTranslationProviderType.ALIYUN
        binding.providerStatus.setText(
            if (config.isConfigured(editing)) {
                R.string.cloud_translation_provider_ready
            } else {
                R.string.cloud_translation_provider_missing
            },
        )
    }

    private fun visibilityOf(
        fields: ProviderFields,
        field: Field,
    ): Int = if (field in fields.visible) View.VISIBLE else View.GONE

    private fun valueIn(
        form: CloudProviderForm,
        field: Field,
    ): String = when (field) {
        Field.ENDPOINT -> form.endpoint
        Field.IDENTIFIER -> form.identifier
        Field.SECRET -> form.secret
        Field.MODEL -> form.model
    }

    /** 每家要显示哪几格、其中哪几格必填。通用接口的 token 是可选项，所以两张集合不同。 */
    private fun fieldsOf(type: CloudTranslationProviderType): ProviderFields = when (type) {
        CloudTranslationProviderType.BAIDU_FANYI -> ProviderFields(
            setOf(Field.IDENTIFIER, Field.SECRET),
            setOf(Field.IDENTIFIER, Field.SECRET),
        )
        CloudTranslationProviderType.OPENAI_COMPATIBLE -> ProviderFields(
            setOf(Field.ENDPOINT, Field.SECRET, Field.MODEL),
            setOf(Field.ENDPOINT, Field.SECRET, Field.MODEL),
        )
        CloudTranslationProviderType.CUSTOM -> ProviderFields(
            setOf(Field.ENDPOINT, Field.SECRET),
            setOf(Field.ENDPOINT),
        )
        CloudTranslationProviderType.ALIYUN -> ProviderFields(
            setOf(Field.IDENTIFIER, Field.SECRET),
            setOf(Field.IDENTIFIER, Field.SECRET),
        )
        CloudTranslationProviderType.KEYWORDS -> ProviderFields(emptySet(), emptySet())
    }

    private fun guideRes(type: CloudTranslationProviderType): Int = when (type) {
        CloudTranslationProviderType.BAIDU_FANYI -> R.string.cloud_translation_provider_guide_baidu
        CloudTranslationProviderType.OPENAI_COMPATIBLE -> R.string.cloud_translation_provider_guide_openai
        CloudTranslationProviderType.CUSTOM -> R.string.cloud_translation_provider_guide_custom
        CloudTranslationProviderType.ALIYUN -> R.string.cloud_translation_provider_guide_aliyun
        // [editing] 在 onViewCreated 里已经排除掉内置云，这里到不了。
        CloudTranslationProviderType.KEYWORDS -> error("内置云没有可填写的凭证")
    }
}
