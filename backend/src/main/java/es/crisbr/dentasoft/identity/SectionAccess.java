package es.crisbr.dentasoft.identity;

/**
 * What a user may do in a section of the configuration area ({@link ConfigurationSection}): the «E» and «V» of the
 * matrix in {@code docs/plan/configuracion.md}. A section the user may not see has no access at all and is not listed.
 *
 * <p>Ordered from most to least: a member with several roles gets the first one that any of their roles gives.
 */
public enum SectionAccess {
    /** Sees and edits the section. */
    EDIT,
    /** Only sees it. */
    VIEW
}
