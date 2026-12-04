package mihon.feature.profile

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import tachiyomi.core.common.preference.PreferenceStore
import java.util.UUID

/**
 * Manages unlimited local profiles, stealth PIN routing, and automatic background locking.
 * Always cold-starts on the safe [DEFAULT_PROFILE_ID] profile so a process restart never leaks a private vault.
 */
@Inject
@SingleIn(AppScope::class)
class ProfileManager(
    preferenceStore: PreferenceStore,
    private val json: Json,
) {
    private val registryPref = preferenceStore.getString(PREF_REGISTRY_KEY, "")

    private val _state = MutableStateFlow(
        ProfileState(
            registry = loadRegistry(),
            activeProfileId = DEFAULT_PROFILE_ID,
        ),
    )
    val state: StateFlow<ProfileState> = _state.asStateFlow()

    val activeProfile: ProfileConfig
        get() = _state.value.activeProfile

    @Synchronized
    fun validateNewProfile(
        displayName: String,
        authPolicy: ProfileAuthPolicy,
        pin: String?,
        isHidden: Boolean,
    ): Result<Unit> = runCatching {
        val cleanName = displayName.trim()
        require(cleanName.isNotEmpty()) { "Profile name cannot be blank" }

        val effectivePolicy = if (isHidden &&
            authPolicy != ProfileAuthPolicy.APP_PIN &&
            authPolicy != ProfileAuthPolicy.BIOMETRIC_OR_PIN
        ) {
            ProfileAuthPolicy.APP_PIN
        } else {
            authPolicy
        }
        val needsPin = effectivePolicy == ProfileAuthPolicy.APP_PIN ||
            effectivePolicy == ProfileAuthPolicy.BIOMETRIC_OR_PIN ||
            isHidden
        if (needsPin) {
            val rawPin = requireNotNull(pin?.trim()) { "PIN is required for PIN-protected or stealth profiles" }
            require(PinHasher.isValidPin(rawPin)) {
                "PIN must be $MIN_PROFILE_PIN_LENGTH-$MAX_PROFILE_PIN_LENGTH digits"
            }
            require(findMatchingPinProfile(rawPin, excludeProfileId = null) == null) {
                "PIN is already used by another profile"
            }
        }
    }

    @Synchronized
    fun createProfile(
        displayName: String,
        authPolicy: ProfileAuthPolicy,
        pin: String? = null,
        isHidden: Boolean = false,
        isNsfwVault: Boolean = false,
        forceSecureScreen: Boolean = isNsfwVault || isHidden || authPolicy != ProfileAuthPolicy.NONE,
        autoLockOnBackground: Boolean = authPolicy != ProfileAuthPolicy.NONE,
        categoryIds: Set<Long> = emptySet(),
    ): Result<ProfileConfig> = runCatching {
        validateNewProfile(displayName, authPolicy, pin, isHidden).getOrThrow()
        val cleanName = displayName.trim()
        val effectivePolicy = if (isHidden &&
            authPolicy != ProfileAuthPolicy.APP_PIN &&
            authPolicy != ProfileAuthPolicy.BIOMETRIC_OR_PIN
        ) {
            ProfileAuthPolicy.APP_PIN
        } else {
            authPolicy
        }
        val needsPin = effectivePolicy == ProfileAuthPolicy.APP_PIN ||
            effectivePolicy == ProfileAuthPolicy.BIOMETRIC_OR_PIN ||
            isHidden
        val hashedPin = if (needsPin) PinHasher.hash(requireNotNull(pin).trim()) else null

        val id = "prof_${UUID.randomUUID().toString().replace("-", "").take(12)}"
        val sanitizedCategoryIds = categoryIds.filter { it != 0L }.toSet()
        val created = ProfileConfig(
            profileId = id,
            displayName = cleanName,
            authPolicy = effectivePolicy,
            isHidden = isHidden,
            isNsfwVault = isNsfwVault,
            forceSecureScreen = forceSecureScreen,
            autoLockOnBackground = autoLockOnBackground,
            categoryIds = sanitizedCategoryIds,
            pinHash = hashedPin,
        )

        // Exclusive category ownership: remove newly claimed categories from sibling custom profiles.
        val updatedProfiles = _state.value.registry.profiles.map { existing ->
            if (existing.isDefault || sanitizedCategoryIds.isEmpty()) {
                existing
            } else {
                existing.copy(categoryIds = existing.categoryIds - sanitizedCategoryIds)
            }
        } + created

        persistRegistry(ProfileRegistry(updatedProfiles))
        created
    }

    @Synchronized
    fun updateProfile(
        profileId: String,
        displayName: String,
        authPolicy: ProfileAuthPolicy,
        newPin: String? = null,
        isHidden: Boolean,
        isNsfwVault: Boolean,
        forceSecureScreen: Boolean,
        autoLockOnBackground: Boolean,
        categoryIds: Set<Long>,
    ): Result<ProfileConfig> = runCatching {
        val current = _state.value.registry.findById(profileId)
            ?: throw IllegalArgumentException("Profile not found: $profileId")
        val cleanName = displayName.trim()
        require(cleanName.isNotEmpty()) { "Profile name cannot be blank" }

        if (current.isDefault) {
            val updated = current.copy(
                displayName = cleanName,
                forceSecureScreen = forceSecureScreen,
            )
            val updatedProfiles = _state.value.registry.profiles.map {
                if (it.profileId == profileId) updated else it
            }
            persistRegistry(ProfileRegistry(updatedProfiles))
            return@runCatching updated
        }

        val effectivePolicy = if (isHidden && authPolicy != ProfileAuthPolicy.APP_PIN &&
            authPolicy != ProfileAuthPolicy.BIOMETRIC_OR_PIN
        ) {
            ProfileAuthPolicy.APP_PIN
        } else {
            authPolicy
        }
        val needsPin = effectivePolicy == ProfileAuthPolicy.APP_PIN ||
            effectivePolicy == ProfileAuthPolicy.BIOMETRIC_OR_PIN ||
            isHidden
        val trimmedNewPin = newPin?.trim().orEmpty()
        val finalPinHash = when {
            !needsPin -> null
            trimmedNewPin.isNotEmpty() -> {
                require(PinHasher.isValidPin(trimmedNewPin)) {
                    "PIN must be $MIN_PROFILE_PIN_LENGTH-$MAX_PROFILE_PIN_LENGTH digits"
                }
                require(findMatchingPinProfile(trimmedNewPin, excludeProfileId = profileId) == null) {
                    "PIN is already used by another profile"
                }
                PinHasher.hash(trimmedNewPin)
            }
            !current.pinHash.isNullOrBlank() -> current.pinHash
            else -> throw IllegalArgumentException("PIN is required for PIN-protected or stealth profiles")
        }

        val sanitizedCategoryIds = categoryIds.filter { it != 0L }.toSet()
        val updated = current.copy(
            displayName = cleanName,
            authPolicy = effectivePolicy,
            isHidden = isHidden,
            isNsfwVault = isNsfwVault,
            forceSecureScreen = forceSecureScreen,
            autoLockOnBackground = autoLockOnBackground,
            categoryIds = sanitizedCategoryIds,
            pinHash = finalPinHash,
        )

        val updatedProfiles = _state.value.registry.profiles.map { existing ->
            when {
                existing.profileId == profileId -> updated
                existing.isDefault || sanitizedCategoryIds.isEmpty() -> existing
                else -> existing.copy(categoryIds = existing.categoryIds - sanitizedCategoryIds)
            }
        }
        persistRegistry(ProfileRegistry(updatedProfiles))
        updated
    }

    @Synchronized
    fun deleteProfile(profileId: String): Result<Unit> = runCatching {
        require(profileId != DEFAULT_PROFILE_ID) { "Default profile cannot be deleted" }
        val existing = _state.value.registry.findById(profileId)
            ?: throw IllegalArgumentException("Profile not found: $profileId")
        val remaining = _state.value.registry.profiles.filterNot { it.profileId == existing.profileId }
        val nextActive = if (_state.value.activeProfileId == profileId) {
            DEFAULT_PROFILE_ID
        } else {
            _state.value.activeProfileId
        }
        persistRegistry(ProfileRegistry(remaining), activeProfileId = nextActive)
    }

    /** Switches directly to a profile whose [ProfileConfig.authPolicy] is [ProfileAuthPolicy.NONE]. */
    @Synchronized
    fun switchToOpenProfile(profileId: String): Result<ProfileConfig> = runCatching {
        val target = _state.value.registry.findById(profileId)
            ?: throw IllegalArgumentException("Profile not found: $profileId")
        require(!target.requiresAuth) { "Profile requires authentication" }
        _state.value = _state.value.copy(activeProfileId = target.profileId)
        target
    }

    /** Called strictly after OS biometric/device authentication succeeds for [profileId]. */
    @Synchronized
    fun activateAfterBiometric(profileId: String): Result<ProfileConfig> = runCatching {
        val target = _state.value.registry.findById(profileId)
            ?: throw IllegalArgumentException("Profile not found: $profileId")
        require(target.supportsBiometric) { "Profile does not allow biometric unlock" }
        _state.value = _state.value.copy(activeProfileId = target.profileId)
        target
    }

    /**
     * Unlocks any visible or stealth hidden profile matching [pin].
     * Evaluates every PIN-enabled profile without short-circuiting so timing does not leak stealth profiles.
     */
    @Synchronized
    fun unlockByPin(pin: String): ProfileConfig? {
        val candidate = pin.trim()
        if (candidate.isEmpty()) return null
        val matched = findMatchingPinProfile(candidate, excludeProfileId = null) ?: return null
        _state.value = _state.value.copy(activeProfileId = matched.profileId)
        return matched
    }

    @Synchronized
    fun lockToDefault(): Boolean {
        if (_state.value.activeProfileId == DEFAULT_PROFILE_ID) return false
        _state.value = _state.value.copy(activeProfileId = DEFAULT_PROFILE_ID)
        return true
    }

    @Synchronized
    fun onAppBackground(): Boolean {
        val active = _state.value.activeProfile
        if (!active.isDefault && active.autoLockOnBackground && active.requiresAuth) {
            _state.value = _state.value.copy(activeProfileId = DEFAULT_PROFILE_ID)
            return true
        }
        return false
    }

    private fun findMatchingPinProfile(pin: String, excludeProfileId: String?): ProfileConfig? {
        var matched: ProfileConfig? = null
        for (profile in _state.value.registry.profiles) {
            if (profile.profileId == excludeProfileId) continue
            if (!profile.supportsPin) continue
            if (PinHasher.verify(pin, profile.pinHash)) {
                matched = profile
            }
        }
        return matched
    }

    private fun persistRegistry(
        registry: ProfileRegistry,
        activeProfileId: String = _state.value.activeProfileId,
    ) {
        val normalized = ensureDefaultProfile(registry)
        val safeActive = if (normalized.findById(activeProfileId) != null) activeProfileId else DEFAULT_PROFILE_ID
        registryPref.set(json.encodeToString(ProfileRegistry.serializer(), normalized))
        _state.value = ProfileState(registry = normalized, activeProfileId = safeActive)
    }

    private fun loadRegistry(): ProfileRegistry {
        val raw = registryPref.get()
        if (raw.isBlank()) return ProfileRegistry()
        val decoded = runCatching {
            json.decodeFromString(ProfileRegistry.serializer(), raw)
        }.getOrElse { ProfileRegistry() }
        return ensureDefaultProfile(decoded)
    }

    private fun ensureDefaultProfile(registry: ProfileRegistry): ProfileRegistry {
        val hasDefault = registry.profiles.any { it.isDefault }
        return if (hasDefault) {
            registry
        } else {
            registry.copy(profiles = listOf(ProfileConfig.defaultProfile()) + registry.profiles)
        }
    }

    companion object {
        private const val PREF_REGISTRY_KEY = "msync_profile_registry_v1"
    }
}
