import React from 'react';

/*
 * Small native stand-ins for the Moonstone components, for the tests only. On a server, Jahia
 * gives the real design system to the module. A test reads what this module passes to each
 * component: the stand-ins put these props on plain elements.
 */

export const Button = ({label, onClick, isDisabled, isLoading, variant, color, size, icon, ...props}) => (
    <button type="button" disabled={isDisabled || isLoading} data-color={color} data-variant={variant} onClick={onClick} {...props}>
        {label}
    </button>
);

/** The variant and the weight show as data attributes, so that a test can read the typography. */
export const Typography = ({children, component: Component = 'span', variant, weight, isNowrap, ...props}) => (
    <Component data-variant={variant} data-weight={weight} {...props}>{children}</Component>
);

/** The layout of a page of the administration: the header, then the content. */
export const LayoutContent = ({header, content, isCentered, isLoading, hasPadding, ...props}) => (
    <div data-layout="content" {...props}>
        {header}
        <div>{content}</div>
    </div>
);

/** The header of a page: the title is the heading of level 1, then the main actions. */
export const Header = ({title, mainActions, ...props}) => (
    <header {...props}>
        <h1>{title}</h1>
        {mainActions && <div data-header="mainActions">{mainActions}</div>}
    </header>
);

export const Paper = ({children, hasPadding, ...props}) => (children ? <section data-paper="true" {...props}>{children}</section> : null);

export const Input = ({value, onChange, isReadOnly, size, ...props}) => (
    <input value={value} readOnly={isReadOnly} data-size={size} onChange={onChange} {...props}/>
);

/** The real Modal closes on Escape through onOpenChange(false); the stand-in does the same. */
export const Modal = ({isOpen, children, onOpenChange, size, ...props}) => (isOpen ? (
    <div role="dialog"
         aria-modal="true"
         {...props}
         onKeyDown={event => {
             if (event.key === 'Escape' && onOpenChange) {
                 onOpenChange(false);
             }
         }}
    >
        {children}
    </div>
) : null);

export const ModalHeader = ({title}) => <header><h2>{title}</h2></header>;
export const ModalBody = ({children, ...props}) => <div {...props}>{children}</div>;
export const ModalFooter = ({children, ...props}) => <footer {...props}>{children}</footer>;

export const PrimaryNavItem = ({label, subtitle, icon, isSelected, badge, ...props}) => (
    <li {...props}>
        {icon}
        <span>{label}</span>
        {subtitle && <span>{subtitle}</span>}
    </li>
);

export const Lock = () => <svg data-testid="icon-lock"/>;
export const Unlock = () => <svg data-testid="icon-unlock"/>;
