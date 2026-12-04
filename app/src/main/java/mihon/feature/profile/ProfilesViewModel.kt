package mihon.feature.profile

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.binding
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext
import tachiyomi.domain.category.interactor.CreateCategoryWithName
import tachiyomi.domain.category.interactor.GetCategories
import tachiyomi.domain.category.model.Category

@Inject
@ViewModelKey
@ContributesIntoMap(AppScope::class, binding = binding<ViewModel>())
class ProfilesViewModel(
    val profileManager: ProfileManager,
    private val getCategories: GetCategories,
    private val createCategoryWithName: CreateCategoryWithName,
) : ViewModel() {

    val profileState: StateFlow<ProfileState> = profileManager.state

    val userCategories: StateFlow<List<Category>> = combine(
        getCategories.subscribe(),
        profileManager.state,
    ) { list, _ ->
        val hiddenLockedCategories = profileManager.lockedProtectedCategoryIds()
        list.filter { !it.isSystemCategory && it.id !in hiddenLockedCategories }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    suspend fun saveProfile(
        editingProfileId: String?,
        displayName: String,
        authPolicy: ProfileAuthPolicy,
        pin: String?,
        isHidden: Boolean,
        isNsfwVault: Boolean,
        forceSecureScreen: Boolean,
        autoLockOnBackground: Boolean,
        selectedCategoryIds: Set<Long>,
        autoCreateCategory: Boolean,
    ): Result<ProfileConfig> = withContext(Dispatchers.Default) {
        val finalCategoryIds = selectedCategoryIds.toMutableSet()
        if (editingProfileId == null) {
            val validation = profileManager.validateNewProfile(
                displayName = displayName,
                authPolicy = authPolicy,
                pin = pin,
                isHidden = isHidden,
            )
            if (validation.isFailure) {
                return@withContext Result.failure(validation.exceptionOrNull()!!)
            }
        }
        if (editingProfileId == null && autoCreateCategory) {
            val cleanName = displayName.trim()
            if (cleanName.isNotEmpty()) {
                val beforeIds = getCategories.await().mapTo(HashSet()) { it.id }
                when (val createResult = createCategoryWithName.await(cleanName)) {
                    CreateCategoryWithName.Result.Success -> {
                        val after = getCategories.await()
                        val created = after.firstOrNull { it.id !in beforeIds && !it.isSystemCategory }
                            ?: after.firstOrNull {
                                it.name.equals(cleanName, ignoreCase = true) && !it.isSystemCategory
                            }
                        if (created != null) {
                            finalCategoryIds += created.id
                        }
                    }
                    is CreateCategoryWithName.Result.InternalError -> {
                        return@withContext Result.failure(createResult.error)
                    }
                }
            }
        }

        if (editingProfileId == null) {
            profileManager.createProfile(
                displayName = displayName,
                authPolicy = authPolicy,
                pin = pin,
                isHidden = isHidden,
                isNsfwVault = isNsfwVault,
                forceSecureScreen = forceSecureScreen,
                autoLockOnBackground = autoLockOnBackground,
                categoryIds = finalCategoryIds,
            )
        } else {
            profileManager.updateProfile(
                profileId = editingProfileId,
                displayName = displayName,
                authPolicy = authPolicy,
                newPin = pin,
                isHidden = isHidden,
                isNsfwVault = isNsfwVault,
                forceSecureScreen = forceSecureScreen,
                autoLockOnBackground = autoLockOnBackground,
                categoryIds = finalCategoryIds,
            )
        }
    }
}
