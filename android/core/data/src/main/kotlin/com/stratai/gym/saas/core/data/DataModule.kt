package com.stratai.gym.saas.core.data

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class DataModule {
    @Binds
    abstract fun trainingRepository(impl: RetrofitTrainingRepository): TrainingRepository

    @Binds
    abstract fun trainerRepository(impl: RetrofitTrainerRepository): TrainerRepository

    @Binds
    abstract fun programsRepository(impl: RetrofitProgramsRepository): ProgramsRepository

    @Binds
    abstract fun catalogRepository(impl: RetrofitCatalogRepository): CatalogRepository

    @Binds
    abstract fun bodyRepository(impl: RetrofitBodyRepository): BodyRepository

    @Binds
    abstract fun mediaUploader(impl: HttpMediaUploader): MediaUploader

    @Binds
    abstract fun photoPreparer(impl: AndroidPhotoPreparer): PhotoPreparer
}
