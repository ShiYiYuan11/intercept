package com.yuan.cenotaph.core;

import net.minecraftforge.fml.loading.moddiscovery.ModFileInfo;
import net.minecraftforge.forgespi.language.IConfigurable;
import net.minecraftforge.forgespi.language.IModFileInfo;
import net.minecraftforge.forgespi.language.IModInfo;
import net.minecraftforge.forgespi.locating.ForgeFeature;
import org.apache.maven.artifact.versioning.ArtifactVersion;
import org.apache.maven.artifact.versioning.DefaultArtifactVersion;

import java.net.URL;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 用**提取到的 mods.toml 声明**构造的 {@link IModInfo}，用于给 Forge 未能加载的 jar 补 ModList 条目。
 *
 * 关键安全点（否则 mod 列表会 NPE）：{@code ModListScreen} 会无条件
 * {@code (ModFileInfo) selectedMod.getOwningFile()} 并调用 {@code getConfig()}。
 * 因此 {@link #getOwningFile()} 必须返回**真实的 ModFileInfo**（默认返回宿主自己的，
 * 见 {@link ModListReflector}）——绝不能返回 null 或伪造对象；{@link #getConfig()} 返回空实现。
 *
 * 参考做法：借用宿主自己的真实 `ModFileInfo` 作为 owningFile（界面会对它做强转），
 * 自身只提供只读的元数据，不伪造 Forge 内部对象。
 */
public final class ExtractedModInfo implements IModInfo {

    private static final IConfigurable EMPTY_CONFIG = new IConfigurable() {
        @Override
        public <T> Optional<T> getConfigElement(String... key) {
            return Optional.empty();
        }

        @Override
        public List<? extends IConfigurable> getConfigList(String... key) {
            return Collections.emptyList();
        }
    };

    private final String modId;
    private final String displayName;
    private final String description;
    private final String authors;
    private final ArtifactVersion version;
    private final ModFileInfo owningFile;

    public ExtractedModInfo(String modId, String displayName, String description, String authors,
                            String version, ModFileInfo owningFile) {
        this.modId = modId;
        this.displayName = displayName == null || displayName.isBlank() ? modId : displayName;
        this.description = description == null ? "" : description;
        this.authors = authors == null ? "" : authors;
        ArtifactVersion v;
        try {
            v = new DefaultArtifactVersion(version == null || version.isBlank() ? "1" : version);
        } catch (Throwable t) {
            v = new DefaultArtifactVersion("1");
        }
        this.version = v;
        this.owningFile = owningFile;
    }

    @Override
    public IModFileInfo getOwningFile() {
        return owningFile;
    }

    @Override
    public String getModId() {
        return modId;
    }

    @Override
    public String getDisplayName() {
        return displayName;
    }

    @Override
    public String getDescription() {
        return description;
    }

    @Override
    public ArtifactVersion getVersion() {
        return version;
    }

    @Override
    public List<? extends ModVersion> getDependencies() {
        return Collections.emptyList();
    }

    @Override
    public List<? extends ForgeFeature.Bound> getForgeFeatures() {
        return Collections.emptyList();
    }

    @Override
    public String getNamespace() {
        return modId;
    }

    @Override
    public Map<String, Object> getModProperties() {
        return Collections.emptyMap();
    }

    @Override
    public Optional<URL> getUpdateURL() {
        return Optional.empty();
    }

    @Override
    public Optional<URL> getModURL() {
        return Optional.empty();
    }

    @Override
    public Optional<String> getLogoFile() {
        return Optional.empty();
    }

    @Override
    public boolean getLogoBlur() {
        return true;
    }

    /** 作者信息放在 config 里（ModListScreen 从 config 读 authors/credits/displayURL）。 */
    @Override
    public IConfigurable getConfig() {
        if (authors.isEmpty()) return EMPTY_CONFIG;
        return AUTHORS_CONFIG;
    }

    private final IConfigurable AUTHORS_CONFIG = new IConfigurable() {
        @Override
        public <T> Optional<T> getConfigElement(String... key) {
            if (key != null && key.length > 0 && "authors".equals(key[0])) {
                return Optional.of((T) authors);
            }
            return Optional.empty();
        }

        @Override
        public List<? extends IConfigurable> getConfigList(String... key) {
            return Collections.emptyList();
        }
    };
}
