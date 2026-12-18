import React from 'react';

/*
 * Small native stand-ins for the Moonstone components, for the tests only. On a server, Jahia
 * gives the real design system to the module. A test reads what this module passes to each
 * component: the stand-ins put these props on plain elements.
 */

export const Button = ({label, onClick, isDisabled, isLoading, variant, color, size, icon, ...props}) => (
    <button type="button" disabled={isDisabled || isLoading} data-color={color} onClick={onClick} {...props}>
        {label}
    </button>
);

export const Typography = ({children, component: Component = 'span', variant, weight, isNowrap, ...props}) => (
    <Component {...props}>{children}</Component>
);

export const Input = ({value, onChange, isReadOnly, ...props}) => (
    <input value={value} readOnly={isReadOnly} onChange={onChange} {...props}/>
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
